package app.remosa.core.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why there is nothing to show, or a file did not open. */
sealed interface FileProblem {
    /** The PC said so. */
    data class Refused(val status: FileStatus) : FileProblem

    /** The PC said nothing. */
    data object NoAnswer : FileProblem
}

/** What there is to show of the PC's files. */
data class FilesView(
    /** The drives and the person's own folders. */
    val places: List<PcFile> = emptyList(),
    /** The folder that is open; empty where the way begins. */
    val path: String = "",
    /** What is in it, or null until the PC has said. */
    val entries: List<PcFile>? = null,
    /** More is coming. */
    val loading: Boolean = false,
    val problem: FileProblem? = null,
    /** The file the PC is opening. */
    val opening: String? = null,
)

/** A file was opened on the PC, or was not: then there is a [problem]. */
data class OpenResult(val name: String, val problem: FileProblem?)

/**
 * Looks through the folders of the PC and has it open files. Nothing on the PC is changed.
 *
 * A folder comes in parts, each of which is asked for until it arrives. The PC remembers the last request, so asking
 * again neither reads the drive again nor opens a file twice.
 *
 * [onPage] and [onOpened] are called from the thread that receives packets.
 */
class FilesClient(private val scope: CoroutineScope, private val timing: Timing = Timing(), private val send: (ByteArray) -> Unit) {

    data class Timing(
        val askAgainMs: Long = 600,
        /** A drive that sleeps takes a while. */
        val giveUpMs: Long = 20_000,
    )

    private val _view = MutableStateFlow(FilesView())
    val view: StateFlow<FilesView> = _view.asStateFlow()

    private val _results = MutableSharedFlow<OpenResult>(extraBufferCapacity = 4)
    val results: SharedFlow<OpenResult> = _results.asSharedFlow()

    private class Waiting<T>(val request: Int, val offset: Int = 0) {
        val answer = CompletableDeferred<T>()
    }

    private val lock = Any()
    private var requests = 0
    private var listing: Job? = null
    private var opening: Job? = null

    @Volatile private var page: Waiting<FilesPage>? = null
    @Volatile private var opened: Waiting<FileOpened>? = null

    /** What folders held when they were last looked at, to show at once on the way back. */
    private val seen = object : LinkedHashMap<String, List<PcFile>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<PcFile>>) = size > REMEMBERED
    }

    /** The page is there to be seen: brings up to date what it shows. */
    fun show() = go(_view.value.path)

    /** Goes to a folder; an empty [path] is where the way begins. */
    fun go(path: String): Unit = synchronized(lock) {
        listing?.cancel()
        val known = seen[path]
        _view.update { it.copy(path = path, entries = known, loading = true, problem = null) }
        listing = scope.launch { load(path, quiet = known != null) }
    }

    /** The folder above the one that is open. */
    fun up() = go(PcPaths.above(_view.value.path, _view.value.places))

    /** Has the PC open a file. One at a time, so that an impatient second tap does not open it twice. */
    fun open(file: PcFile): Unit = synchronized(lock) {
        val path = PcPaths.of(_view.value.path, file)
        if (opening?.isActive == true) return
        _view.update { it.copy(opening = path) }
        opening = scope.launch {
            val request = nextRequest()
            val waiting = Waiting<FileOpened>(request).also { opened = it }
            val answer = ask(waiting) { FileCodec.open(request, path) }
            finishOpening(file.name, if (answer == null) FileProblem.NoAnswer else problemOf(answer.status))
        }
        opening?.invokeOnCompletion { _view.update { if (it.opening == path) it.copy(opening = null) else it } }
    }

    private fun finishOpening(name: String, problem: FileProblem?) {
        opened = null
        _view.update { it.copy(opening = null) }
        _results.tryEmit(OpenResult(name, problem))
    }

    private suspend fun load(path: String, quiet: Boolean) {
        val request = nextRequest()
        val got = ArrayList<PcFile>()
        while (true) {
            val offset = got.size
            val waiting = Waiting<FilesPage>(request, offset)
            synchronized(lock) { if (_view.value.path == path) page = waiting }
            val answer = ask(waiting) { FileCodec.list(request, offset, path) }
            val problem = if (answer == null) FileProblem.NoAnswer else problemOf(answer.status)
            if (problem != null) {
                // What is known already is worth more than a silence, but not than a "no".
                show(path) { it.copy(entries = it.entries.takeIf { problem == FileProblem.NoAnswer }, loading = false, problem = problem) }
                return
            }
            got += answer!!.entries
            val whole = got.size >= answer.total || answer.entries.isEmpty()
            if (whole) synchronized(lock) { seen[path] = got.toList() }
            if (whole || !quiet) {
                show(path) {
                    it.copy(
                        entries = got.toList(),
                        loading = !whole,
                        places = if (path.isEmpty()) got.toList() else it.places,
                    )
                }
            }
            if (whole) return
        }
    }

    /** Changes the view, unless the person has gone elsewhere meanwhile. */
    private fun show(path: String, change: (FilesView) -> FilesView) = _view.update { if (it.path == path) change(it) else it }

    private suspend fun <T> ask(waiting: Waiting<T>, message: () -> ByteArray): T? = withTimeoutOrNull(timing.giveUpMs) {
        var answer: T? = null
        while (answer == null) {
            send(message())
            answer = withTimeoutOrNull(timing.askAgainMs) { waiting.answer.await() }
        }
        answer
    }

    private fun nextRequest(): Int = synchronized(lock) { requests = (requests + 1) and 0xFF; requests }

    private fun problemOf(status: FileStatus) = if (status == FileStatus.DONE) null else FileProblem.Refused(status)

    fun onPage(answer: FilesPage) {
        page?.takeIf { it.request == answer.request && it.offset == answer.offset || answer.status != FileStatus.DONE && it.request == answer.request }
            ?.answer?.complete(answer)
    }

    fun onOpened(answer: FileOpened) {
        opened?.takeIf { it.request == answer.request }?.answer?.complete(answer)
    }

    /**
     * The connection is a new one, to which the PC has nothing remembered. Asking again to open a file could open it
     * a second time, so that is given up.
     */
    fun reconnected(): Unit = synchronized(lock) {
        val file = _view.value.opening ?: return
        opening?.cancel()
        finishOpening(file.substringAfterLast('\\'), FileProblem.NoAnswer)
    }

    /** Another PC has other files. */
    fun forget(): Unit = synchronized(lock) {
        listing?.cancel()
        opening?.cancel()
        page = null
        opened = null
        seen.clear()
        _view.value = FilesView()
    }

    private companion object {
        const val REMEMBERED = 30
    }
}
