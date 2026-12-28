package dittotrace.footprint.libraries

import dittotrace.board.Footprint
import dittotrace.board.files.FootprintFormat
import dittotrace.board.files.footprintFormat
import dittotrace.model.LibraryId
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FootprintLibraryTest {
    private val resistor = kicadFile("qa/data/libraries/Resistor_SMD.pretty/R_0402_1005Metric.kicad_mod")

    private fun small(name: String) = """(footprint "$name" (version 20241229) (generator "x") (layer "F.Cu")
        (property "Reference" "REF**" (at 0 0 0) (layer "F.SilkS") (uuid "00000000-0000-4000-8000-000000000001"))
        (property "Value" "$name" (at 0 1 0) (layer "F.Fab") (uuid "00000000-0000-4000-8000-000000000002"))
        (pad "1" smd rect (at 1 0) (size 1 1) (layers "F.Cu") (uuid "00000000-0000-4000-8000-000000000003")))""".encodeToByteArray()

    private val library = FootprintLibrary.ofFolder(
        "/parts/My.pretty/",
        mapOf(
            "R10.kicad_mod" to resistor,
            "R9.kicad_mod" to small("old name"),
            "bad.kicad_mod" to "(footprint".encodeToByteArray(),
            "readme.md" to resistor,
        ),
    )

    private fun open(library: FootprintLibrary, name: String): Footprint = checkNotNull(library.open(name)).value

    @Test
    fun footprintsAreCalledWhatTheirFilesAre() {
        assertEquals("My", library.name)
        assertEquals(listOf("R9", "R10", "bad"), library.names)
        assertEquals(LibraryId("My", "R9"), open(library, "R9").source)
        assertNull(library.open("old name"))
    }

    @Test
    fun oneBadFileDoesNotHideTheOthers() {
        val opened = library.openAll()
        assertEquals(listOf("R9", "R10"), opened.footprints.map { it.source.name })
        assertEquals(setOf("bad"), opened.problems.keys)
    }

    @Test
    fun savingWhatDidNotChangeLeavesTheFileAlone() {
        assertSame(library, library.with(open(library, "R10")))
        assertTrue(library.edited { it.copy(description = it.description) }.changesSince(library).isEmpty)
    }

    @Test
    fun onlyChangedFilesAreWritten() {
        val changed = library.edited { if (it.source.name == "R9") it.copy(description = "a resistor") else it }
        val changes = changed.changesSince(library)
        assertEquals(setOf("R9.kicad_mod"), changes.written.keys)
        assertEquals(emptySet(), changes.removed)
        assertEquals(FootprintFormat.KICAD_9, footprintFormat(changes.written.values.single()))
        assertEquals("a resistor", open(changed, "R9").description)
    }

    @Test
    fun aNewNameGoesIntoTheValueToo() {
        val plain = FootprintLibrary("My", mapOf("part" to small("part")))
        val renamed = plain.renamed("part", "Part 2")
        val changes = renamed.changesSince(plain)
        assertEquals(setOf("Part 2.kicad_mod"), changes.written.keys)
        assertEquals(setOf("part.kicad_mod"), changes.removed)
        assertEquals("Part 2", open(renamed, "Part 2").value)
        assertEquals(setOf("PART"), plain.renamed("part", "PART").files.keys)
        assertEquals("old name", open(library.renamed("R9", "R11"), "R11").value)
    }

    @Test
    fun namesThatNoFolderTakesAreRefused() {
        assertEquals(NameProblem.EMPTY, library.problemWithName(" "))
        assertEquals(NameProblem.CHARACTERS, library.problemWithName("a:b"))
        assertEquals(NameProblem.CHARACTERS, library.problemWithName("1/4W"))
        assertEquals(NameProblem.TAKEN, library.problemWithName("R9"))
        assertEquals(NameProblem.TAKEN_IN_OTHER_CASE, library.problemWithName("r9"))
        assertNull(library.problemWithName("R 9,5"))
        assertEquals("r9_2", library.freeName("r9"))
        assertEquals("1_4W", library.freeName("1/4W "))
        val error = assertFailsWith<FootprintNameError> { library.with(open(library, "R9").called("a:b")) }
        assertEquals(NameProblem.CHARACTERS, error.problem)
    }

    @Test
    fun filesStayInTheFormatOfTheLibraryWhileItHoldsAllOfThem() {
        val old = FootprintLibrary("My", mapOf("part" to small("part")))
        assertEquals(FootprintFormat.KICAD_9, old.format)
        val part = open(old, "part")
        assertEquals(FootprintFormat.KICAD_9, old.formatFor(part.called("new")))
        assertEquals(FootprintFormat.KICAD_11, old.formatFor(part.copy(height = 1_000_000)))
        assertEquals(FootprintFormat.KICAD_10, old.formatFor(part.copy(sameNumbersAreJoined = true)))
        val newer = old.savedAs(FootprintFormat.KICAD_10)
        assertEquals(FootprintFormat.KICAD_10, newer.format)
        assertSame(newer.files["part"], newer.savedAs(FootprintFormat.KICAD_10).files["part"])
        assertContentEquals(old.savedAs(FootprintFormat.KICAD_9).files["part"], old.files["part"])
    }

    @Test
    fun aFootprintOfABoardLosesWhatTheDesignMadeOfIt() {
        val part = open(library, "R9")
        val placed = part.copy(
            transform = part.transform.copy(scaleX = 2.0, scaleY = 2.0),
            fields = part.fields.map { it.withValue(if (it.name == "Reference") "R1" else "10k") },
            pads = part.pads.map { it.copy(net = 3, pinName = "A") },
            attributes = setOf(Footprint.Attribute.NOT_FITTED),
            isLocked = true,
        )
        val plain = placed.forLibrary("R")
        assertEquals(LibraryId("", "R"), plain.source)
        assertEquals(NO_REFERENCE to "R", plain.reference to plain.value)
        val pad = plain.pads.single()
        assertEquals(0 to "", pad.net to pad.pinName)
        assertEquals(2_000_000, pad.at.x)
        assertEquals(2_000_000, pad.stack.main.size.x)
        assertTrue(plain.transform.isIdentity && !plain.isLocked && plain.attributes.isEmpty())
    }
}
