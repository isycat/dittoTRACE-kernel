package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.SchematicOrigin
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MM = 1_000_000

class RenumberingTest {
    private val random = Random(1)

    private fun uuid(end: String) = Uuid.parse("00000000-0000-0000-0000-0000000000$end")!!

    private fun part(
        reference: String,
        x: Int = 0,
        y: Int = 0,
        isOnBack: Boolean = false,
        path: List<Uuid> = emptyList(),
        isLocked: Boolean = false,
    ) = Footprint(
        Uuid.random(random),
        LibraryId("", ""),
        if (isOnBack) Layer.BACK_COPPER else Layer.FRONT_COPPER,
        Transform(Point(x * MM, y * MM)),
        fields = listOf(
            FootprintField(
                FootprintField.REFERENCE,
                BoardText(Uuid.random(random), StyledText(reference, TextFormat(Point(MM, MM))), Point.ZERO, Layer.FRONT_SILK),
            ),
        ),
        origin = SchematicOrigin(UuidPath(path)),
        isLocked = isLocked,
    )

    private fun board(vararg parts: Footprint) = Board().edited { parts.forEach(::add) }

    private val Board.references get() = all<Footprint>().map { it.reference }.toList()

    @Test
    fun copiesOnReusedSheetsShareANumber() {
        val (a, b, c) = listOf("b1", "b2", "b3").map(::uuid)
        val package5 = UuidPath(listOf(b, uuid("a5")))
        // The third sheet comes first, so that its copy without a suffix leads.
        val suffixes = mapOf(
            UuidPath(listOf(c)) to SheetSuffix(0, ""),
            UuidPath(listOf(b)) to SheetSuffix(1, "_M2"),
            UuidPath(listOf(a)) to SheetSuffix(2, "_M1"),
            UuidPath() to SheetSuffix(3, ""),
            package5 to SheetSuffix(4, "_M1"),
        )
        val first = part("R4_M1", path = listOf(a, uuid("a1")))
        val second = part("R4_M2", path = listOf(b, uuid("a1")))
        val bare = part("R4", path = listOf(c, uuid("a1")))
        val stale = part("R7_M1", path = listOf(b, uuid("a2")))
        val twin = part("R4", path = listOf(uuid("a3")))
        val unit = part("U9_M1", path = package5.steps)
        val all = listOf(first, second, bare, stale, twin, unit)
        val splits = splitReferences(all, suffixes)
        assertEquals(listOf(bare.id, bare.id, bare.id), listOf(first, second, bare).map { splits.getValue(it.id).leader })
        assertTrue(splits.getValue(stale.id).isUnclear)
        assertEquals(twin.id, splits.getValue(twin.id).leader)
        assertEquals("U9", splits.getValue(unit.id).base)
        assertTrue(splitReferences(all, null).getValue(first.id).isUnclear)

        val parts =
            listOf(bare.copy(transform = Transform(Point(0, 90 * MM))), first, part("R20", y = 50, path = listOf(uuid("a4"))), second)
        val result = board(*parts.toTypedArray()).renumbered(Renumbering(suffixes = suffixes))
        assertEquals(listOf("R2", "R2_M1", "R1", "R2_M2"), result.board.references)
    }

    @Test
    fun aNumberForASuffixNeedsTheSchematic() {
        val sheet = uuid("11")
        val child = part("R72", path = listOf(sheet, uuid("22")))
        assertTrue(splitReferences(listOf(child), null).getValue(child.id).isUnclear)
        assertFalse(splitReferences(listOf(child), emptyMap()).getValue(child.id).isUnclear)
        val split = splitReferences(listOf(child), mapOf(UuidPath(listOf(sheet)) to SheetSuffix(0, "2"))).getValue(child.id)
        assertEquals(listOf("R7", "2", false), listOf(split.base, split.suffix, split.isUnclear))
    }

    @Test
    fun numbersGoByRows() {
        val board = board(part("R9", 20, 0), part("C5", 0, 0), part("R7", 0, 0), part("R8", 10, 10), part("R3", 0, 10))
        assertEquals(listOf("R2", "C1", "R1", "R4", "R3"), board.renumbered(Renumbering()).board.references)
        val columns = Renumbering(Heading.LEFT, Heading.UP, SideNumbering(start = 10))
        assertEquals(listOf("R10", "C10", "R13", "R11", "R12"), board.renumbered(columns).board.references)
    }

    @Test
    fun theBackIsReadAsItIsSeen() {
        val board = board(part("R9", 0, 0), part("R8", 0, 0, isOnBack = true), part("R7", 10, 0, isOnBack = true))
        assertEquals(listOf("R1", "R3", "R2"), board.renumbered(Renumbering()).board.references)
        val apart = Renumbering(back = SideNumbering(100, "B_"))
        assertEquals(listOf("R1", "B_R101", "B_R100"), board.renumbered(apart).board.references)
        assertEquals(
            listOf("R1", "R3", "R2"),
            board.renumbered(apart).board.renumbered(Renumbering(back = SideNumbering(null, "B_", true))).board.references,
        )
    }

    @Test
    fun whatIsKeptIsNotGivenAgain() {
        val parts = listOf(part("R2", 0), part("R9", 1), part("R8", 2), part("TP5", 3), part("REF**", 4), part("R1", 5, isLocked = true))
        val how =
            Renumbering(only = parts.filterNot { it.reference == "R2" }.map { it.id }.toSet(), keepsLocked = true, kept = listOf("TP*"))
        val result = board(*parts.toTypedArray()).renumbered(how)
        assertEquals(listOf("R2", "R3", "R4", "TP5", "REF**", "R1"), result.board.references)
        assertEquals(listOf(parts[4].id), result.unnumbered)
    }

    @Test
    fun nothingChangesWhereReferencesWouldBeDoubled() {
        val parts = listOf(part("R2", 0), part("R2", 1), part("R9", 2))
        val board = board(*parts.toTypedArray())
        val result = board.renumbered(Renumbering(only = setOf(parts[2].id)))
        assertEquals(setOf("R2"), result.duplicates)
        assertEquals(board.references, result.board.references)
        assertEquals(listOf("R2", "R3", "R9"), board.withDuplicatesRenumbered(listOf(parts[1].id)).references)
    }
}
