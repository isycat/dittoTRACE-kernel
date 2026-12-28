package dittotrace.easyeda

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.geometry.Point
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryGraphic
import dittotrace.schematic.PinDirection
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.schematic.files.writeSymbolLibrary
import dittotrace.schematic.named
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class EasyEdaSymbolTest {
    private fun part(vararg units: List<String>) =
        assertIs<EasyEdaAnswer.Found>(EasyEda.read(Answers.part(listOf("PAD~RECT~4000~3000~5~5~1~~1~0~~0~id"), units.toList()))).part

    @Test
    fun pinsStandOnTheGrid() {
        val symbol = assertNotNull(part(Answers.PINS).symbol)
        val pins = symbol.pins.associateBy { it.number }
        assertEquals(
            listOf(Point(-101_600, -25_400), PinDirection.RIGHT, PinType.INPUT),
            pins.getValue("1").let {
                listOf(it.at, it.direction, it.type)
            },
        )
        assertEquals(
            listOf(PinDirection.LEFT, PinShape.INVERTED_CLOCK, PinType.PASSIVE),
            pins.getValue("2").let {
                listOf(it.direction, it.shape, it.type)
            },
        )
        assertEquals(PinDirection.DOWN to PinType.POWER_INPUT, pins.getValue("3").let { it.direction to it.type })
        assertEquals(PinDirection.UP to PinType.OUTPUT, pins.getValue("4").let { it.direction to it.type })
        assertEquals(setOf(25_400), pins.values.map { it.length }.toSet())
        assertEquals("N1", pins.getValue("1").name)
    }

    @Test
    fun theBodyIsFilledAsBodiesAre() {
        val graphics = assertNotNull(part(Answers.PINS).symbol).items.filterIsInstance<LibraryGraphic>().map { it.graphic }
        assertEquals(Fill.Kind.BACKGROUND, graphics.single { it.figure is Figure.Rectangle }.fill.kind)
        assertEquals(Fill.Kind.OUTLINE, graphics.single { it.figure is Figure.Circle }.fill.kind)
    }

    @Test
    fun fieldsSayWhatThePartIs() {
        val read = part(Answers.PINS)
        val symbol = assertNotNull(read.symbol)
        assertEquals("EasyEDA:MADE_UP", "${symbol.id}")
        val texts = FieldKind.OF_SYMBOLS.map { symbol.field(it)?.text }
        assertEquals(listOf("U", "MU-1", "EasyEDA:MADE-2", "https://example.org/mu1.pdf", ""), texts)
        assertEquals(listOf("C901", "MU-1", "ALPHA"), listOf("LCSC", "MPN", "Manufacturer").map { symbol.fields.named(it)?.text })
        assertEquals(listOf("The footprint has no pads for these pins of the symbol: 2, 3, 4."), read.notices)
    }

    @Test
    fun unitsAreDrawnEachAboutItsOwnMiddle() {
        val one = listOf(Answers.pin(1, 100, 100, 180, "h 10"), Answers.pin(2, 140, 100, 0, "h -10"))
        val two =
            listOf(
                Answers.pin(3, 500, 700, 180, "h 10"),
                "PG~520 690 540 710 520 710~#880000~1~0~none~id~0",
                "T~L~500~690~0~#000~Arial~7pt~~~~comment~hi~1~start~id~0",
            )
        val symbol = assertNotNull(part(one, two).symbol)
        assertEquals(2, symbol.unitCount)
        assertEquals(listOf(1, 1, 2), symbol.pins.map { it.unit })
        assertEquals(listOf(Point(-50_800, 0), Point(50_800, 0), Point.ZERO), symbol.pins.map { it.at })
        val again = readSymbolLibrary(writeSymbolLibrary(listOf(symbol))).symbols.values.single()
        assertEquals(symbol.items.size, again.items.size)
        assertEquals(symbol.pins.map { it.at }, again.pins.map { it.at })
    }

    @Test
    fun otherShapes() {
        val shapes = listOf(
            Answers.pin(1, 100, 100, 180, "h 10"),
            "PL~100 100 110 100 110 120~#880000~1~1~none~id~0",
            "PT~M 100 100 L 110 100 L 110 110 Z~#880000~1~0~#880000~id~0",
            "A~M 100 100 A 10 10 0 0 1 120 100~~#880000~1~0~none~id~0",
            "E~100~100~5~10~#880000~1~0~none~id~0",
            "C~100~100~5~#880000~1~0~none~id~0",
            "XX~1",
        )
        val read = part(shapes)
        val figures = assertNotNull(read.symbol).items.filterIsInstance<LibraryGraphic>().map { it.graphic.figure }
        assertEquals(1, figures.count { it is Figure.Arc })
        assertEquals(1, figures.count { it is Figure.Ellipse })
        assertEquals(1, figures.count { it is Figure.Circle })
        assertEquals(3, figures.count { it is Figure.Polygon })
        assertEquals(listOf("XX (1) of the symbol could not be read."), read.notices)
    }
}
