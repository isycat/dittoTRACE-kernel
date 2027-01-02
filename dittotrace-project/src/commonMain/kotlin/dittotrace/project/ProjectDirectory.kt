package dittotrace.project

import dittotrace.drawing.format.FileHead

/** A directory that a project is opened from. Paths start at it, with `/` between their steps. */
interface ProjectDirectory {
    /** The content of a file, or null where there is none. */
    fun read(path: String): ByteArray?

    /** The names of what is in the directory at [path], which is empty for this one itself. Those of directories end in `/`. */
    fun list(path: String): List<String>
}

/** A project that was opened from a directory, and what of that is not part of it. */
class OpenedProject(
    val project: Project,

    /** Files and directories, these with a `/` at the end, that are not of the project. They stay behind when it is saved elsewhere. */
    val others: List<String>,

    /** Files of the project that are not there, or have names that not every system can store. */
    val missing: List<String>,

    /** Those of [missing] that are sheets. */
    internal val missingSheets: Set<String> = emptySet(),
)

/** Whether [file] is the own file of a project in a directory, and not one with a whole project in it or something else. */
fun isHeadFile(file: ByteArray): Boolean {
    val text = file.copyOf(minOf(file.size, FileHead.START.length + MARK)).decodeToString().removePrefix("\uFEFF")
    return text.startsWith(FileHead.START)
}

/** How many bytes the mark takes that some editors put before a text. */
private const val MARK = 3

/**
 * Opens the project in [directory] from its own file there, [ProjectHead.FILE]. To it belongs all that is in its folders, and what the
 * file names elsewhere. Stops with a [ProjectError] where there is no project.
 */
fun openProject(directory: ProjectDirectory): OpenedProject {
    val file = directory.read(ProjectHead.FILE) ?: refuse("There is no ${ProjectHead.FILE}")
    val collector = Collector(directory)
    for (folder in listOf(SCHEMATIC, BOARDS, PARTS, FILES, LIBRARIES)) collector.addAll(folder)
    val head = inFile(ProjectHead.FILE) { readHead(file, fileShelf(collector.files)) }
    checkApart(head.boards.map { it.file })
    collector.addSheets(head)
    for (board in head.boards) collector.add(board)
    for (path in head.attached) collector.addNamed(path)
    for (row in head.libraries.flatMap { it.rows }) {
        val path = row.uri.removePrefix(IN_PROJECT)
        if (path != row.uri && isSafePath(path)) collector.addNamed(path)
    }
    collector.addIfThere(IGNORE_FILE)
    checkApart(collector.files.keys)
    return OpenedProject(
        Project(head, ProjectFiles.of(collector.files)),
        collector.others(),
        collector.missing.sorted(),
        collector.missingSheets,
    )
}

/**
 * Whether a new project can be saved in [directory] without a mix-up: nothing is in it, or only what a new repository of Git starts with,
 * which is its own files, a readme and a licence. No project has files of these names, so that they stay as they are.
 */
fun canTakeProject(directory: ProjectDirectory): Boolean = directory.list("").all { name ->
    name.startsWith(".git") || name in OF_SYSTEMS || (!name.endsWith('/') && name.substringBefore('.').uppercase() in OF_REPOSITORIES)
}

private val OF_REPOSITORIES = setOf("README", "LICENSE", "LICENCE", "COPYING")

private class Collector(private val directory: ProjectDirectory) {
    val files = LinkedHashMap<String, ByteArray>()
    val missing = LinkedHashSet<String>()
    val missingSheets = HashSet<String>()
    private val lists = HashMap<String, List<String>>()

    private fun list(folder: String) = lists.getOrPut(folder) { directory.list(folder.removeSuffix("/")) }

    fun addAll(folder: String) {
        for (name in list(folder)) {
            if (isLocal(name)) continue
            if (name.endsWith('/')) addAll(folder + name) else addNamed(folder + name)
        }
    }

    fun addIfThere(path: String): Boolean {
        if (path in files) return true
        val bytes = (if (isSafePath(path)) directory.read(path) else null) ?: return false
        files[path] = bytes
        return true
    }

    /** Adds the file, or all of the folder, at [path]. */
    fun addNamed(path: String) {
        if (addIfThere(path)) return
        val before = files.size
        if (isSafePath(path)) addAll("$path/")
        if (files.size == before) missing += path
    }

    fun addSheets(head: ProjectHead) {
        files += sheetFiles(head) { path -> directory.read(path).also { if (it == null) missingSheets += path } }
        missing += missingSheets
    }

    fun add(board: ProjectBoard) {
        if (!addIfThere(board.file)) missing += board.file
        if (!addIfThere(if (board.isLocked) board.fillFile else board.cacheFile) && board.isLocked) missing += board.fillFile
    }

    /** What is there beside the files of the project: whole folders where nothing in them is one. */
    fun others(): List<String> {
        val folders = files.keys.flatMapTo(hashSetOf("", CACHE)) { path ->
            path.indices.filter { path[it] == '/' }.map { path.substring(0, it + 1) }
        }
        return (folders - CACHE).flatMap { folder ->
            list(folder).map { folder + it }.filter { path ->
                path !in files && path !in folders && path != ProjectHead.FILE && !isLocal(path.removeSuffix("/").substringAfterLast('/'))
            }
        }.sorted()
    }
}

/** Whether a file or directory called [name] only matters where it is: what users see, copies KiCad makes, and Git's own. */
internal fun isLocal(name: String): Boolean = name.removeSuffix("/").let { plain ->
    plain in LOCAL || LOCAL_STARTS.any(plain::startsWith) || LOCAL_ENDS.any(plain::endsWith)
}

private val LOCAL_STARTS = listOf(".git", "_autosave-")
private val LOCAL_ENDS = listOf(".kicad_prl", "-bak", "-backups", ".lck")
private val OF_SYSTEMS = setOf(".DS_Store", "Thumbs.db", "desktop.ini")
private val LOCAL = OF_SYSTEMS + setOf("fp-info-cache", ".history")

/** One step of saving a project in a directory. */
sealed interface SavingStep {
    val path: String

    /** Writes [content] to a new file beside the one at [path], which then takes its name, so that there is always a whole one. */
    class Write(override val path: String, val content: ByteArray) : SavingStep

    data class Remove(override val path: String) : SavingStep
}

/**
 * What to do, one step after another, to a directory that has the project [before] in it, or where that is null no project, so that it
 * has this one. Files that are the same are left alone. Wherever this is broken off, no file is missing that another one names.
 *
 * The first and the last step are to the file that [openSavedProject] goes by, and have to be done in their places with the rest. Where
 * earlier savings were broken off since [before], [brokenOff] are the projects that they were of, as any of their files can be there.
 */
fun Project.savingSteps(before: Project?, brokenOff: List<Project> = emptyList()): List<SavingStep> {
    val own = withHead()
    val there = before?.let { listOf(it) + brokenOff }.orEmpty().map { it.withHead() }
    val changed = own.keys.filter { path -> there.isEmpty() || !there.all { own.isSame(path, it) } } - IGNORE_FILE
    val designs = head.boards.mapTo(HashSet()) { it.file } + sheetFiles(head, files::get).keys
    val rank = { path: String ->
        when (path) {
            ProjectHead.FILE -> 2
            in designs -> 1
            else -> 0
        }
    }
    val writes = changed.sortedWith(compareBy({ rank(it) }, { it })).map { SavingStep.Write(it, own.getValue(it)) }
    val gone = (before?.let { listOf(it) + brokenOff } ?: brokenOff).flatMapTo(HashSet()) { it.files.keys } - own.keys - IGNORE_FILE
    return SaveMark.around(writes + gone.sorted().map(SavingStep::Remove))
}

private fun Project.withHead(): ProjectFiles = files + (ProjectHead.FILE to headFile)
