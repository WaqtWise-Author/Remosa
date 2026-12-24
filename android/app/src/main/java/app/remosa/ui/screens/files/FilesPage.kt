package app.remosa.ui.screens.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.remosa.R
import app.remosa.core.files.FileKind
import app.remosa.core.files.FileProblem
import app.remosa.core.files.FileStatus
import app.remosa.core.files.FilesView
import app.remosa.core.files.PcFile
import app.remosa.core.files.PcPaths
import app.remosa.ui.components.IconTile
import app.remosa.ui.theme.RemosaTheme
import app.remosa.ui.theme.Spacing
import java.util.Locale

/** What the Files page can ask for. */
interface FilesActions {
    fun showFiles()
    fun goToFolder(path: String)
    fun openFile(file: PcFile)

    companion object {
        /** Does nothing; for previews and tests. */
        val None = object : FilesActions {
            override fun showFiles() = Unit
            override fun goToFolder(path: String) = Unit
            override fun openFile(file: PcFile) = Unit
        }
    }
}

/** The page wired to the connection. */
@Composable
fun FilesPageRoute(view: FilesView, actions: FilesActions) {
    LifecycleStartEffect(actions) {
        actions.showFiles()
        onStopOrDispose { }
    }
    FilesPage(view, actions)
}

/**
 * The PC's folders, to find a file in and open it over there. Going back goes up a folder, until the way begins.
 */
@Composable
fun FilesPage(view: FilesView, actions: FilesActions, modifier: Modifier = Modifier) {
    // A search belongs to the folder it was made in. Null while nobody searches.
    var search by rememberSaveable(view.path) { mutableStateOf<String?>(null) }
    val positions = remember { mutableMapOf<String, LazyListState>() }
    val way = remember(view.path, view.places) { PcPaths.crumbs(view.path, view.places) }

    BackHandler(enabled = view.path.isNotEmpty() || search != null) {
        if (search != null) search = null else actions.goToFolder(PcPaths.above(view.path, view.places))
    }

    Column(modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (view.path.isNotEmpty()) {
            Places(view.places, chosen = way.firstOrNull()?.path, onSelect = actions::goToFolder)
            val words = search
            if (words == null) {
                Way(way.map { it.name }, onStep = { actions.goToFolder(way[it].path) }, onSearch = { search = "" })
            } else {
                SearchField(words, onChange = { search = it }, onClose = { search = null })
            }
        }
        val shown = remember(view.entries, search) { view.entries?.let { matching(it, search.orEmpty()) } }
        val problem = view.problem
        when {
            shown == null && problem != null -> Note(problemText(problem)) {
                TextButton(onClick = { actions.goToFolder(view.path) }) { Text(stringResource(R.string.files_try_again)) }
            }
            shown == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = RemosaTheme.extended.signal)
            }
            shown.isEmpty() && !view.loading -> Note(
                search?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.files_none_called, it.trim()) }
                    ?: stringResource(R.string.files_empty),
            )
            else -> Entries(
                view, shown,
                state = positions.getOrPut(view.path) { LazyListState() },
                onTap = { if (it.kind == FileKind.FILE) actions.openFile(it) else actions.goToFolder(PcPaths.of(view.path, it)) },
            )
        }
    }
}

/** The entries whose names have every one of the [words] in them. */
internal fun matching(entries: List<PcFile>, words: String): List<PcFile> {
    val wanted = words.split(' ').filter { it.isNotBlank() }
    return if (wanted.isEmpty()) entries else entries.filter { file -> wanted.all { file.name.contains(it, ignoreCase = true) } }
}

/** The drives and the person's own folders, one tap away wherever they are. */
@Composable
private fun Places(places: List<PcFile>, chosen: String?, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        for (place in places) {
            val path = place.path ?: continue
            FilterChip(
                selected = path == chosen,
                onClick = { onSelect(path) },
                label = { Text(place.name, style = MaterialTheme.typography.labelLarge) },
                border = null,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    selectedContainerColor = RemosaTheme.extended.signal,
                    selectedLabelColor = RemosaTheme.extended.onSignal,
                ),
            )
        }
    }
}

/** The way to the folder that is open. Every step is a way back to it. */
@Composable
private fun Way(names: List<String>, onStep: (Int) -> Unit, onSearch: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The folder that is open is at the end, so that is what a long way shows.
        val scroll = rememberScrollState(Int.MAX_VALUE)
        LaunchedEffect(names, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
        Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            names.forEachIndexed { index, name ->
                if (index > 0) {
                    Icon(
                        Icons.Rounded.ChevronRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
                    )
                }
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onStep(index) }
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (index == names.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        IconButton(onClick = onSearch) { Icon(Icons.Rounded.Search, stringResource(R.string.files_search)) }
    }
}

@Composable
private fun SearchField(words: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = words,
        onValueChange = onChange,
        placeholder = { Text(stringResource(R.string.files_search)) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = { IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.files_search_close)) } },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.xs).focusRequester(focus),
    )
}

@Composable
private fun Entries(view: FilesView, entries: List<PcFile>, state: LazyListState, onTap: (PcFile) -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        LazyColumn(Modifier.fillMaxWidth(), state = state) {
            items(entries) { file ->
                FileRow(file, opening = view.opening != null && view.opening == PcPaths.of(view.path, file)) { onTap(file) }
            }
        }
    }
}

@Composable
private fun FileRow(file: PcFile, opening: Boolean, onClick: () -> Unit) {
    val isFile = file.kind == FileKind.FILE
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 66.dp)
            .padding(horizontal = 12.dp, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (isFile) {
            IconTile(iconOf(file))
        } else {
            IconTile(iconOf(file), container = MaterialTheme.colorScheme.primaryContainer, content = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detailOf(file)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        when {
            opening -> CircularProgressIndicator(Modifier.size(22.dp), color = RemosaTheme.extended.signal, strokeWidth = 3.dp)
            !isFile -> Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun detailOf(file: PcFile): String? = when (file.kind) {
    FileKind.FILE -> file.size?.let(::sizeText)
    FileKind.FOLDER -> file.size?.toInt()?.let {
        if (it == 0) stringResource(R.string.files_empty_folder) else pluralStringResource(R.plurals.files_items, it, it)
    }
    FileKind.DRIVE, FileKind.PLACE -> null
}

/** The way Explorer rounds: a file that is not empty is never "0 KB". */
internal fun sizeText(bytes: Long): String {
    var size = bytes / 1024.0
    if (size <= 1000) return "${kotlin.math.ceil(size).toLong()} KB"
    for (unit in listOf("MB", "GB", "TB")) {
        size /= 1024
        if (size < 1000 || unit == "TB") {
            return if (size < 9.95) String.format(Locale.ROOT, "%.1f", size).removeSuffix(".0") + " $unit" else "${Math.round(size)} $unit"
        }
    }
    error("unreachable")
}

private val VIDEOS = setOf("mp4", "mkv", "avi", "mov", "wmv", "m4v", "webm", "flv", "mpg", "mpeg", "ts", "m2ts", "3gp", "vob")
private val SOUNDS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "ac3", "dts")
private val PICTURES = setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "tif", "tiff", "svg")

private fun iconOf(file: PcFile): ImageVector = when (file.kind) {
    FileKind.FOLDER -> Icons.Rounded.Folder
    FileKind.DRIVE -> Icons.Rounded.Storage
    FileKind.PLACE -> if (file.name == "Downloads") Icons.Rounded.Download else Icons.Rounded.DesktopWindows
    FileKind.FILE -> when (file.name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        in VIDEOS -> Icons.Rounded.Movie
        in SOUNDS -> Icons.Rounded.MusicNote
        in PICTURES -> Icons.Rounded.Image
        else -> Icons.Rounded.Description
    }
}

/** What stands where the entries would be. */
@Composable
private fun Note(text: String, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterVertically),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action()
    }
}

@Composable
private fun problemText(problem: FileProblem): String = stringResource(
    when (problem) {
        FileProblem.NoAnswer -> R.string.files_no_answer
        is FileProblem.Refused -> when (problem.status) {
            FileStatus.NOT_FOUND -> R.string.files_folder_gone
            FileStatus.NO_ACCESS -> R.string.files_folder_no_access
            FileStatus.NOT_READY -> R.string.files_not_ready
            FileStatus.LOCKED -> R.string.files_locked
            else -> R.string.files_folder_failed
        }
    },
)

/** What to say about a file that was to be opened; the name goes into it. */
internal fun openedText(problem: FileProblem?): Int = when (problem) {
    null -> R.string.files_opened
    FileProblem.NoAnswer -> R.string.files_open_no_answer
    is FileProblem.Refused -> when (problem.status) {
        FileStatus.NOT_FOUND -> R.string.files_open_gone
        FileStatus.NO_ACCESS -> R.string.files_open_no_access
        FileStatus.NOTHING_OPENS_IT -> R.string.files_open_nothing
        FileStatus.LOCKED -> R.string.files_open_locked
        else -> R.string.files_open_failed
    }
}
