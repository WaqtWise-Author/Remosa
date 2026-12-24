package app.remosa.core.files

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class FileKind { FOLDER, FILE, DRIVE, PLACE }

/** How a request about the PC's files went. */
enum class FileStatus { DONE, NOT_FOUND, NO_ACCESS, NOT_READY, NOTHING_OPENS_IT, LOCKED, FAILED }

/** Something in a folder of the PC. */
data class PcFile(
    val kind: FileKind,
    val name: String,
    /** Bytes in a file, things in a folder; null if the PC did not say. */
    val size: Long? = null,
    /** Where it is, if that does not follow from the folder it is in. */
    val path: String? = null,
)

/** Part of what is in a folder: the entries from number [offset] on, of [total]. */
data class FilesPage(val request: Int, val status: FileStatus, val offset: Int, val total: Int, val entries: List<PcFile>)

data class FileOpened(val request: Int, val status: FileStatus)

/**
 * The messages about the PC's files. Numbers are little-endian, and texts are UTF-8 after their length in 16 bits.
 *
 *  - `[0x17][request][u16 offset][path]` asks for a folder; no path asks where to begin
 *  - `[0x18][request][path]` opens a file
 *  - `[0x87][request][status][u16 offset][u16 total]{[kind][u64 size][name][path]}*` part of a folder
 *  - `[0x88][request][status]` how opening went
 */
object FileCodec {
    const val LIST: Byte = 0x17
    const val OPEN: Byte = 0x18
    const val PAGE: Byte = 0x87.toByte()
    const val OPENED: Byte = 0x88.toByte()

    fun list(request: Int, offset: Int, path: String): ByteArray {
        val name = path.toByteArray()
        return little(6 + name.size).put(LIST).put(request.toByte()).putShort(offset.toShort())
            .putShort(name.size.toShort()).put(name).array()
    }

    fun open(request: Int, path: String): ByteArray {
        val name = path.toByteArray()
        return little(4 + name.size).put(OPEN).put(request.toByte()).putShort(name.size.toShort()).put(name).array()
    }

    /** Null for anything that is cut short or makes no sense. */
    fun parsePage(buf: ByteArray, len: Int): FilesPage? {
        if (len < 7) return null
        val from = ByteBuffer.wrap(buf, 1, len - 1).order(ByteOrder.LITTLE_ENDIAN)
        val request = from.byte()
        val status = statusOf(from.byte())
        val offset = from.short()
        val total = from.short()
        val entries = buildList {
            while (from.hasRemaining()) {
                if (from.remaining() < 9) return null
                val kind = FileKind.values().getOrNull(from.byte()) ?: return null
                val size = from.long.takeIf { it >= 0 }
                val name = from.text() ?: return null
                val path = from.text() ?: return null
                add(PcFile(kind, name, size, path.ifEmpty { null }))
            }
        }
        return FilesPage(request, status, offset, total, entries)
    }

    fun parseOpened(buf: ByteArray, len: Int): FileOpened? =
        if (len < 3) null else FileOpened(buf[1].toInt() and 0xFF, statusOf(buf[2].toInt() and 0xFF))

    private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.byte() = get().toInt() and 0xFF
    private fun ByteBuffer.short() = getShort().toInt() and 0xFFFF

    private fun ByteBuffer.text(): String? {
        if (remaining() < 2) return null
        val length = short()
        if (remaining() < length) return null
        return String(ByteArray(length).also { get(it) }, Charsets.UTF_8)
    }

    /** What a newer PC says and this version does not know is a failure like any other. */
    private fun statusOf(code: Int) = FileStatus.values().getOrElse(code) { FileStatus.FAILED }
}
