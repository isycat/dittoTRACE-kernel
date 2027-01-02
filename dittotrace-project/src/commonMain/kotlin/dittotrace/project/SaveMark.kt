package dittotrace.project

import dittotrace.model.Uuid

/**
 * The file in the directory of a project that says whether its last save is complete. It changes with every save, and is written last.
 * Git does not take it along, and does not change it.
 */
const val SAVE_FILE: String = "${CACHE}save"

/** What [SAVE_FILE] says: a word, and an id that no other save has. */
object SaveMark {
    private const val SAVING = "saving"
    private const val SAVED = "saved"

    /** The [steps] of a save with those before and after them that tell readers of it. */
    internal fun around(steps: List<SavingStep>): List<SavingStep> {
        val id = Uuid.random()
        fun mark(word: String) = SavingStep.Write(SAVE_FILE, "$word $id\n".encodeToByteArray())
        return listOf(SavingStep.Write(IGNORE_FILE, IGNORE_ALL), mark(SAVING)) + steps + mark(SAVED)
    }

    /** Whether all files are there by [mark], which is null where no save ever left one, as after a clone with Git. */
    fun isComplete(mark: ByteArray?): Boolean = mark == null || mark.decodeToString().startsWith("$SAVED ")
}

/**
 * Opens the project in [directory] as [openWholeProject] does, but only as one save left it. Gives null where a save is under way, was
 * broken off, or came in between: then the project is to be opened again later, and what was read of it before still holds.
 *
 * [directory] has to read its files when it is asked for them, and not ahead. Changes by other programs, such as Git, are not told of.
 */
fun openSavedProject(directory: ProjectDirectory): OpenedProject? {
    val mark = directory.read(SAVE_FILE)
    if (!SaveMark.isComplete(mark)) return null
    fun isStill() = directory.read(SAVE_FILE).contentEquals(mark)
    val opened = try {
        openWholeProject(directory)
    } catch (error: ProjectError) {
        // Files of two saves need not fit together.
        if (isStill()) throw error
        null
    }
    return opened?.takeIf { isStill() }
}

/** As [openProject], but stops with a [ProjectError] too where a sheet or a board of the project is not there, or the copper of a locked one. */
fun openWholeProject(directory: ProjectDirectory): OpenedProject {
    val opened = openProject(directory)
    val boards = opened.project.head.boards.flatMap { listOf(it.file, it.fillFile) }
    val needed = opened.missing.filter { it in boards || it in opened.missingSheets }
    if (needed.isNotEmpty()) refuse("Files of the project are not there: ${needed.joinToString()}")
    return opened
}

/**
 * The files of this to watch in its directory, by their paths there. [SAVE_FILE] is among them, and alone is enough to hear of saves. The
 * others change before it in a save, and without it where Git or another program changes them.
 */
val Project.watchedFiles: Set<String> get() = files.keys.filterTo(linkedSetOf(SAVE_FILE, ProjectHead.FILE)) { !it.startsWith(CACHE) }
