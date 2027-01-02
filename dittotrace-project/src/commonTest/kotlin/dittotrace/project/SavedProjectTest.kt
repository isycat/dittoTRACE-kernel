package dittotrace.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedProjectTest {
    private val disk = HashMap<String, ByteArray>()
    private val first = amp().withNewBoard("Pocket").updated()
    private val second = first.withoutBoard(first.head.boards.last()).renamed("Second")

    private fun take(step: SavingStep) {
        when (step) {
            is SavingStep.Write -> disk[step.path] = step.content
            is SavingStep.Remove -> disk -= step.path
        }
    }

    private fun open() = openSavedProject(MemoryDirectory(disk))?.project

    private fun mark() = disk.getValue(SAVE_FILE).decodeToString()

    @Test
    fun aProjectOpensOnlyWhenAllOfASaveIsThere() {
        for ((project, before) in listOf(first to null, second to first)) {
            val steps = project.savingSteps(before)
            for (step in steps.dropLast(1)) {
                take(step)
                if (step.path != IGNORE_FILE) assertNull(open(), step.path)
            }
            take(steps.last())
            assertSameFiles(project.toDirectory() - IGNORE_FILE, assertNotNull(open()).toDirectory() - IGNORE_FILE)
        }
    }

    @Test
    fun whatASaveChangesIsToldBeforeAndAfter() {
        for (before in listOf(null, first)) {
            val paths = second.savingSteps(before).map { it.path }
            assertEquals(listOf(IGNORE_FILE, SAVE_FILE, SAVE_FILE), paths.take(2) + paths.last())
            assertEquals(2, paths.count { it == SAVE_FILE })
        }
    }

    @Test
    fun aSaveWithoutChangesIsANewOne() {
        first.savingSteps(null).forEach(::take)
        val mark = mark()
        first.savingSteps(first).forEach(::take)
        assertNotEquals(mark, mark())
        assertNotNull(open())
    }

    @Test
    fun aSaveThatComesInBetweenIsNoticed() {
        first.savingSteps(null).forEach(::take)
        val kept = MemoryDirectory(disk)
        var isSaved = false
        val directory = object : ProjectDirectory by kept {
            override fun read(path: String): ByteArray? = kept.read(path).also {
                // All of another save fits between two files.
                if (path == ProjectHead.FILE && !isSaved) {
                    isSaved = true
                    second.savingSteps(first).forEach(::take)
                }
            }
        }
        assertNull(openSavedProject(directory))
        assertEquals("Second", openSavedProject(directory)?.project?.head?.name)
    }

    @Test
    fun aProjectFromACloneOpens() {
        disk += first.toDirectory().filterKeys { !it.startsWith(CACHE) }
        assertNotNull(open())
        disk -= ProjectHead.FILE
        assertFailsWith<ProjectError> { open() }
    }

    @Test
    fun aProjectWithoutOneOfItsBoardsOrSheetsIsRefused() {
        first.savingSteps(null).forEach(::take)
        for (path in first.head.boards.map { it.file } + first.head.sheets.map { it.file }) {
            val content = checkNotNull(disk.remove(path))
            assertTrue(path in assertFailsWith<ProjectError> { open() }.message.orEmpty())
            disk[path] = content
        }
        assertNotNull(open())
    }

    @Test
    fun theFilesToWatchAreThoseOfTheDirectory() {
        first.savingSteps(null).forEach(::take)
        assertEquals(disk.keys.filter { !it.startsWith(CACHE) }.toSet() + SAVE_FILE, first.watchedFiles)
    }

    @Test
    fun aSaveAfterOneThatWasBrokenOffPutsAllRight() {
        first.savingSteps(null).forEach(::take)
        second.savingSteps(first).dropLast(1).forEach(::take)
        // What the broken one changed is as before again, so that by what was saved last nothing is to be written.
        first.savingSteps(first, listOf(second)).forEach(::take)
        assertSameFiles(first.toDirectory() - IGNORE_FILE, assertNotNull(open()).toDirectory() - IGNORE_FILE)
    }
}
