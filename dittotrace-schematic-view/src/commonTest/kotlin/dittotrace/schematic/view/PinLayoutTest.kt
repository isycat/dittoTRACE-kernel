package dittotrace.schematic.view

import dittotrace.drawing.HorizontalAlign
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinAlternate
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinNumberDisplay
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.placed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val TEXT = LibraryPin.DEFAULT_TEXT_SIZE

private fun pin(number: String, name: String = "GND", display: PinNumberDisplay = PinNumberDisplay.ALL, length: Int = 200 * MIL) =
    LibraryPin(number, name, PinType.BIDIRECTIONAL, length = length, numberDisplay = display)

private fun LibraryPin.layout(nameOffset: Int = 0, names: Boolean = true, by: SymbolOrientation = SymbolOrientation.TURN_0) = PinLayout(
    placed(by, Point.ZERO) as LibraryPin,
    PinStyle(DrawingStyle(), nameOffset, names, showsNumbers = true, tallestName = nameSize),
    direction.swapsSides(by),
)

private val PIN_1_TO_5 = pin("[1-5]", "A", length = 50 * MIL).copy(at = Point(0, 250 * MIL), direction = PinDirection.DOWN)
private val PIN_6_TO_11 = pin("[6,7,9-11]", "B", length = 50 * MIL).copy(at = Point(0, -340 * MIL), direction = PinDirection.UP)
private val TURNS = SymbolOrientation.entries.filter { !it.isMirrored }
private val SHORT_FORMS = listOf(PinNumberDisplay.FIRST_AND_ICON, PinNumberDisplay.FIRST_AND_COUNT, PinNumberDisplay.ICON_ONLY)

private fun PinLayout.isUpright() = pin.direction == PinDirection.UP || pin.direction == PinDirection.DOWN

/** How far [p] is to the right of an upright pin, or below one that lies. */
private fun PinLayout.across(p: Point) = if (isUpright()) p.x - pin.at.x else p.y - pin.at.y

class PinLayoutTest {
    @Test
    fun numbersHaveShortForms() {
        fun lines(number: String, display: PinNumberDisplay, length: Int = 5_000_000) = numberLines(number, length, 50_000, display)
        assertEquals(listOf("3"), lines("[7,3,5]", PinNumberDisplay.FIRST))
        assertEquals(listOf("[1,2,3]"), lines("[1,2,3]", PinNumberDisplay.ALL))
        assertEquals(listOf("1", "2", "3"), lines("[1,2,3]", PinNumberDisplay.ALL, 1))
    }

    @Test
    fun listsAreSummedUpAroundTheIcon() {
        assertEquals(StackSummary("5", "5"), StackSummary.of("[5-9]", PinNumberDisplay.FIRST_AND_COUNT))
        assertEquals(StackSummary("3", "3"), StackSummary.of("[7,3,5]", PinNumberDisplay.FIRST_AND_COUNT))
        assertEquals(StackSummary("3", ""), StackSummary.of("[7,3,5]", PinNumberDisplay.FIRST_AND_ICON))
        assertEquals(StackSummary("", ""), StackSummary.of("[1,2,3]", PinNumberDisplay.ICON_ONLY))
        for (display in listOf(PinNumberDisplay.ALL, PinNumberDisplay.FIRST)) assertNull(StackSummary.of("[1,2,3]", display))
        for (number in listOf("[4]", "4", "[1,2")) for (display in SHORT_FORMS) assertNull(StackSummary.of(number, display))
    }

    @Test
    fun iconIsBetweenTheFirstNumberAndTheCount() {
        for (display in SHORT_FORMS) assertNull(pin("4", display = display).layout().stackIconBox)
        for (display in listOf(
            PinNumberDisplay.ALL,
            PinNumberDisplay.FIRST,
        )) {
            assertNull(pin("[1,2,3]", display = display).layout().stackIconBox)
        }

        val both = pin("[1,2,3]", display = PinNumberDisplay.FIRST_AND_COUNT).layout()
        val (first, count) = both.number
        val icon = assertNotNull(both.stackIconBox)
        val box = assertNotNull(both.numberBox)
        assertEquals(listOf("1", "3"), both.number.map { it.text })
        assertTrue(both.number.all { it.format.horizontal == HorizontalAlign.LEFT })
        assertTrue(icon.left >= first.at.x + textExtent("1", TEXT).x)
        assertTrue(icon.right <= count.at.x)
        assertEquals(TEXT * 3 / 5, count.format.size.y)
        assertEquals(TEXT / 5, count.at.y - first.at.y)
        assertTrue(count.at in box)
        assertEquals(100 * MIL, box.center.x)

        val noCount = pin("[1,2,3]", display = PinNumberDisplay.FIRST_AND_ICON).layout()
        assertEquals(listOf(first.at.y), noCount.number.map { it.at.y })
        assertTrue(assertNotNull(noCount.stackIconBox).left >= noCount.number.single().at.x)
    }

    @Test
    fun iconCanStandAlone() {
        val layout = pin("[1,2,3]", display = PinNumberDisplay.ICON_ONLY).layout()
        assertTrue(layout.number.isEmpty())
        val icon = assertNotNull(layout.stackIconBox)
        val box = assertNotNull(layout.numberBox)
        assertTrue(icon.left >= box.left && icon.right <= box.right && icon.intersects(box))
        assertTrue(box.height >= TEXT)
        val hidden = pin("[1,2,3]", display = PinNumberDisplay.FIRST_AND_COUNT).copy(numberSize = 0).layout().stackIconBox
        assertTrue(assertNotNull(hidden).width > 0 && hidden.height > 0)
    }

    @Test
    fun iconAtTheNameFollowsTheSettingAndTheName() {
        assertNull(pin("[1,2,3]").layout().nameIconBox)
        assertNull(pin("4").copy(showsStackAtName = true).layout().nameIconBox)
        for (display in PinNumberDisplay.entries) {
            for (offset in listOf(0, 40 * MIL)) {
                val layout = pin("[1,2,3]", display = display).copy(showsStackAtName = true).layout(offset)
                assertFalse(assertNotNull(layout.nameIconBox).intersects(assertNotNull(layout.nameBox)))
            }
        }
        assertNull(pin("[1,2,3]").copy(showsStackAtName = true, nameSize = 0).layout().nameIconBox)
    }

    @Test
    fun iconOfOtherUsesIsBesideTheName() {
        val many = pin("[1,2]").copy(
            showsStackAtName = true,
            alternates = mapOf("CLK" to PinAlternate("CLK", PinType.INPUT, PinShape.CLOCK)),
        )
        val layout = many.layout(40 * MIL)
        val name = assertNotNull(layout.nameBox)
        val uses = assertNotNull(layout.alternatesBox)
        val icon = assertNotNull(layout.nameIconBox)
        assertTrue(name.right < uses.left && uses.right < icon.left)
    }

    @Test
    fun shortFormTakesNoMoreRoomThanItNeeds() {
        fun width(number: String, display: PinNumberDisplay) = pin(number, display = display).layout().box().width
        val long = "[1000000,2000000,3000000]"
        assertTrue(width(long, PinNumberDisplay.FIRST) < width(long, PinNumberDisplay.ALL))
        assertEquals(width("[1,2,3]", PinNumberDisplay.ICON_ONLY), width(long, PinNumberDisplay.ICON_ONLY))
    }

    @Test
    fun wideNumberGoesPastTheEndOfThePinAndNotOverItsRoot() {
        for (direction in PinDirection.entries) {
            val pin = pin("[18-27]", display = PinNumberDisplay.FIRST_AND_COUNT, length = 100 * MIL).copy(direction = direction)
            val layout = pin.layout()
            val box = assertNotNull(layout.numberBox)
            assertTrue(assertNotNull(layout.stackIconBox) in box)
            val ends = listOf(box.origin, box.end).map { it.x * direction.step.x + it.y * direction.step.y }
            assertTrue(ends.min() < 0 && ends.max() <= pin.length + 1)
        }
    }

    @Test
    fun iconBarsFollowTheTextBeside() {
        val extent = StackIcon.extent(1000)
        for (isUpright in listOf(false, true)) {
            val bars = StackIcon.bars(1000, isUpright)
            assertEquals(3, bars.size)
            for (bar in bars) assertEquals(extent.x.toLong(), if (isUpright) bar.height else bar.width)
            val all = bars.reduce { a, b -> a.merged(b) }
            assertEquals(extent.y.toLong(), if (isUpright) all.width else all.height)
        }
    }

    @Test
    fun numbersStayClearOfThePin() {
        for (pin in listOf(PIN_1_TO_5, PIN_6_TO_11)) {
            for (turn in TURNS) {
                val layout = pin.layout(by = turn)
                val box = assertNotNull(layout.numberBox)
                assertFalse(box.intersects(layout.pin.at, layout.pin.root))
                assertTrue(box.inflated(2 * pin.length).intersects(layout.pin.at, layout.pin.root))
            }
        }
    }

    @Test
    fun nameAndNumberHaveSidesOfTheirOwn() {
        for (pin in listOf(PIN_1_TO_5, PIN_6_TO_11, pin("J1.1", "GPIO28").copy(direction = PinDirection.LEFT))) {
            for (turn in TURNS) {
                val layout = pin.layout(by = turn)
                assertTrue(layout.number.sumOf { layout.across(it.at) } > 0)
                assertTrue(layout.across(assertNotNull(layout.name).at) < 0)
            }
        }
    }

    @Test
    fun textsAreAsFarFromThePinHoweverItLies() {
        fun gaps(pin: LibraryPin, names: Boolean) = TURNS.map { turn ->
            val layout = pin.layout(names = names, by = turn)
            fun gap(box: Box) = minOf(abs(layout.across(box.origin)), abs(layout.across(box.end)))
            val middle = layout.number.map { layout.across(it.at) }.average()
            listOf(abs(middle).toInt(), gap(assertNotNull(layout.numberBox)), layout.nameBox?.let(::gap) ?: 0)
        }

        fun assertSame(gaps: List<List<Int>>) {
            for (i in gaps[0].indices) assertTrue(gaps.maxOf { it[i] } - gaps.minOf { it[i] } <= 1)
        }
        for (names in listOf(true, false)) {
            assertSame(gaps(PIN_1_TO_5, names))
            assertSame(gaps(PIN_6_TO_11, names))
        }
    }

    @Test
    fun sidesAreSwappedWhereThePinIsMirroredAcross() {
        val across = listOf(PinDirection.RIGHT, PinDirection.LEFT)
        for (direction in PinDirection.entries) {
            assertFalse(direction.swapsSides(SymbolOrientation.TURN_0))
            assertTrue(direction.swapsSides(SymbolOrientation.TURN_180))
            assertEquals(direction !in across, direction.swapsSides(SymbolOrientation.MIRROR_Y))
            assertEquals(direction in across, direction.swapsSides(SymbolOrientation.MIRROR_X))
        }
    }

    @Test
    fun numberInManyLinesIsMirroredWithItsPin() {
        fun offset(pin: LibraryPin, by: SymbolOrientation) = pin.layout(names = false, by = by).let { layout ->
            layout.number.map { layout.across(it.at) }.average()
        }
        val upright = pin("[8,11,16,19]", length = 50 * MIL).copy(direction = PinDirection.UP)
        val lying = pin("[1,2,3,4]", length = 50 * MIL)
        assertTrue(offset(upright, SymbolOrientation.TURN_0) < 0)
        assertEquals(-offset(upright, SymbolOrientation.TURN_0), offset(upright, SymbolOrientation.MIRROR_Y))
        assertTrue(offset(lying, SymbolOrientation.TURN_0) < 0)
        assertEquals(-offset(lying, SymbolOrientation.TURN_0), offset(lying, SymbolOrientation.MIRROR_X))
        val plain = pin("12", length = 100 * MIL).copy(direction = PinDirection.LEFT)
        assertTrue(offset(plain, SymbolOrientation.TURN_0) < 0)
        assertEquals(offset(plain, SymbolOrientation.TURN_0), offset(plain, SymbolOrientation.MIRROR_X))
    }

    @Test
    fun boxHoldsNumbersInManyLines() {
        val long = pin((1..25).joinToString(",", "[", "]"), length = 100 * MIL)
        for (direction in PinDirection.entries) {
            for (by in SymbolOrientation.entries) {
                val layout = long.copy(direction = direction).layout(names = false, by = by)
                assertEquals(25, layout.number.size)
                assertEquals(2, layout.braces.size)
                val middle = layout.number[12].at
                assertTrue(middle in layout.box())
            }
        }
    }

    @Test
    fun textsOfPinsSideBySideStayApart() {
        val pins = List(4) { i ->
            pin("J1.${i + 1}", "GPIO${28 + i}", length = 100 * MIL).copy(at = Point(0, i * 200 * MIL), direction = PinDirection.LEFT)
        }
        for (turn in listOf(SymbolOrientation.TURN_0, SymbolOrientation.TURN_90)) {
            val boxes = pins.map { it.layout(by = turn) }.map { listOf(assertNotNull(it.nameBox), assertNotNull(it.numberBox)) }
            for (i in boxes.indices) {
                for (j in 0 until i) {
                    for (a in boxes[i]) for (b in boxes[j]) assertFalse(a.intersects(b))
                }
            }
        }
    }

    @Test
    fun nameAndNumberAreAsFarFromTheLine() {
        val layout = pin("14", "SDI").layout()
        assertEquals(-layout.across(assertNotNull(layout.name).at), layout.across(layout.number.single().at))
    }

    @Test
    fun nameInsideReadsAwayFromTheRoot() {
        for (direction in PinDirection.entries) {
            val layout = pin("1", "CLK").copy(direction = direction).layout(nameOffset = 40 * MIL)
            val name = assertNotNull(layout.name)
            assertEquals(layout.pin.at + direction.step * (240 * MIL), name.at)
            val isBackward = direction == PinDirection.LEFT || direction == PinDirection.DOWN
            assertEquals(if (isBackward) HorizontalAlign.RIGHT else HorizontalAlign.LEFT, name.format.horizontal)
            assertTrue(layout.across(layout.number.single().at) < 0)
            assertTrue(layout.box().let { name.at in it && layout.pin.at in it })
        }
    }
}
