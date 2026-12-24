package app.remosa.core.files

/** A step of the way to a folder, to go back to. */
data class Crumb(val name: String, val path: String)

/** The names and places of the PC's files, which are written the way Windows does. */
object PcPaths {

    /** Where [file] is, when it was found in [folder]. */
    fun of(folder: String, file: PcFile): String = file.path ?: (folder.removeSuffix("\\") + "\\" + file.name)

    /** The way to [path] from the place it is under, or from its drive. */
    fun crumbs(path: String, places: List<PcFile>): List<Crumb> {
        if (path.isEmpty()) return emptyList()
        val start = places
            .filter { it.kind == FileKind.PLACE && it.path != null && isIn(path, it.path) }
            .maxByOrNull { it.path!!.length }
        val names = path.removeSuffix("\\").split('\\')
        var at = start?.path?.removeSuffix("\\") ?: names.first()
        val known = at.split('\\').size
        val first = if (start != null) Crumb(start.name, at) else Crumb(at, "$at\\")
        return listOf(first) + names.drop(known).map { name ->
            at = "$at\\$name"
            Crumb(name, at)
        }
    }

    /** The folder above, as [crumbs] shows the way; empty above the first. */
    fun above(path: String, places: List<PcFile>): String = crumbs(path, places).dropLast(1).lastOrNull()?.path.orEmpty()

    private fun isIn(path: String, folder: String): Boolean {
        val base = folder.removeSuffix("\\")
        return path.equals(base, ignoreCase = true) || path.startsWith("$base\\", ignoreCase = true)
    }
}
