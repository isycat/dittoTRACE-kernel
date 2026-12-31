package dittotrace.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Every handle whose item differs, as `handle: before -> after`. */
private fun changes(older: Table<String>, newer: Table<String>) =
    buildList { newer.changesSince(older) { handle, before, after -> add("$handle: $before -> $after") } }

class TableTest {
    @Test
    fun editsLeaveTheOlderTableWhole() {
        val table = Table.of(List(100) { "item $it" })
        val edited = table.edited {
            this[70] = "new"
            remove(3)
            assertEquals(100, add("last"))
        }
        assertEquals("item 70" to "new", table[70] to edited[70])
        assertEquals("item 3" to null, table[3] to edited.find(3))
        assertEquals(100 to 100, table.size to edited.size)
        assertNull(table.find(100))
        assertEquals("last", edited[100])
        assertFailsWith<NoSuchElementException> { edited[3] }
    }

    @Test
    fun handlesAreNeverUsedAgain() {
        val table = Table.of(listOf("a", "b")).edited { remove(1) }
        assertEquals(2, table.edit().add("c"))
        assertEquals(1, table.size)
    }

    @Test
    fun changesNameOnlyWhatDiffers() {
        val table = Table.of(List(5000) { "$it" })
        val edited = table.edited {
            this[4097] = "x"
            remove(12)
            this[13] = this[13]
        }
        assertEquals(listOf("12: 12 -> null", "4097: 4097 -> x"), changes(table, edited))
        assertEquals(listOf("12: null -> 12", "4097: x -> 4097"), changes(edited, table))
        assertEquals(emptyList(), changes(table, table.edited { }))
    }

    @Test
    fun changesAcrossATableThatGrew() {
        val small = Table.of(listOf("a", "b"))
        val large = small.edited { repeat(3000) { add("$it") } }
        assertEquals(3000, changes(small, large).size)
        assertEquals("2: null -> 0", changes(small, large).first())
        assertEquals(3000, changes(large, small).size)
    }

    @Test
    fun anEditorGoesOnAfterItsTableIsTaken() {
        val editor = Table<String>().edit()
        editor.add("a")
        val first = editor.table()
        editor[0] = "b"
        assertEquals("a" to "b", first[0] to editor.table()[0])
    }

    @Test
    fun randomEditsMatchAMap() {
        val random = Random(7)
        val expected = mutableMapOf<Int, String>()
        var table = Table<String>()
        repeat(200) { round ->
            table = table.edited {
                repeat(random.nextInt(60)) {
                    val handle = if (end == 0) 0 else random.nextInt(end)
                    when {
                        random.nextInt(3) != 0 -> "$round.$it".let { item -> expected[add(item)] = item }
                        handle !in expected -> remove(handle)
                        random.nextBoolean() -> {
                            remove(handle)
                            expected -= handle
                        }
                        else -> "$round.$it".let { item ->
                            this[handle] = item
                            expected[handle] = item
                        }
                    }
                }
            }
            assertEquals(expected.size, table.size)
        }
        assertEquals(expected.keys.sorted(), table.handles.toList())
        assertEquals(expected.keys.sorted().map { expected[it] }, table.items)
    }
}

class DocumentTest {
    private data class Append(val text: String) : Command<String> {
        override val name get() = "Add $text"

        override fun applyTo(design: String) = if (design.length + text.length >
            5
        ) {
            Outcome.Refused("too long", listOf(1))
        } else {
            Outcome.Done(if (text.isEmpty()) design else design + text)
        }
    }

    @Test
    fun undoAndRedoWalkTheStates() {
        val document = Document("")
        val seen = mutableListOf<String>()
        val stop = document.listen { seen += "${it.before}>${it.after} ${it.kind}" }
        document.run(Append("a"))
        document.run(Append("b"))
        document.undo()
        assertEquals("a" to listOf("Add b"), document.current to document.redoable)
        document.redo()
        stop()
        document.undo()
        document.run(Append("c"))
        assertEquals("ac", document.current)
        assertEquals(emptyList(), document.redoable)
        assertEquals(listOf("Add c", "Add a"), document.undoable)
        assertEquals(listOf(">a DONE", "a>ab DONE", "ab>a UNDONE", "a>ab REDONE"), seen)
    }

    @Test
    fun refusedAndEmptyCommandsLeaveNoStep() {
        val document = Document("abc")
        assertEquals(Outcome.Refused("too long", listOf(1)), document.run(Append("def")))
        document.run(Append(""))
        assertEquals("abc" to emptyList(), document.current to document.undoable)
        assertEquals(false, document.undo())
    }

    @Test
    fun amendingReplacesTheLastStep() {
        val document = Document("")
        for (text in listOf("a", "b", "c")) document.amend(Append(text))
        assertEquals("c", document.current)
        document.undo()
        assertEquals("", document.current)
    }

    @Test
    fun oldStepsAreForgottenPastTheLimit() {
        val document = Document("", undoLimit = 2)
        repeat(4) { document.run(Append("a")) }
        repeat(3) { document.undo() }
        assertEquals("aa", document.current)
    }

    @Test
    fun derivedResultsStandUntilWhatTheyReadChanges() {
        val lengths = Derived<Pair<String, String>, Int>({ listOf(it.first) }) { design, last -> design.first.length + (last?.result ?: 0) }
        val first = "ab"
        assertEquals(2, lengths[first to "x"])
        assertEquals(2, lengths[first to "y"])
        assertEquals(1, lengths.runs)
        assertEquals(5, lengths["abc" to "y"])
        assertEquals(2, lengths.runs)
    }
}
