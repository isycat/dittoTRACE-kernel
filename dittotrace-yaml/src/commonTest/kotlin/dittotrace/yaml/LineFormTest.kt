package dittotrace.yaml

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PLACES = 6

private enum class Shape { ROUND, LONG_SLOT }

private object Hole : LineForm("hole") {
    val at = first("place", ValueKind.PLACE)
    val size = word("size", ValueKind.LENGTH)
    val span = word("span", ValueKind.LAYER and ValueKind.LAYER)
    val turned = word("turned", ValueKind.ANGLE)
    val shape = word("shape", ValueKind.choice(Shape.entries))
    val count = word("count", ValueKind.WHOLE)
    val isLocked = word("locked")
    val id = word("id", ValueKind.ID)
}

private object Path : LineForm(isRun = true) {
    val layer = first("layer", ValueKind.LAYER)
    val isLocked = word("locked")
}

private fun reader(line: String) = YamlNode.of(line.encodeToByteArray(), PLACES).line()

class LineFormTest {
    @Test
    fun aLineIsWrittenInItsOrderAndReadInAny() {
        val id = Uuid.ofName("x")
        val values = LineValues(Hole)
        values[Hole.id] = id
        values.say(Hole.isLocked, true)
        values[Hole.count] = 1L shl 40
        values.say(Hole.shape, Shape.LONG_SLOT, Shape.ROUND)
        values[Hole.turned] = Angle(22.5)
        values[Hole.span] = Layer.FRONT_COPPER to Layer.inner(3)
        values[Hole.size] = 300_000
        values[Hole.at] = Point(1_000_000, -2_500_000)
        val expected = "hole 1,-2.5 size 0.3 span front inner3 turned 22.5 shape long-slot count 1099511627776 locked id $id"
        val file = YamlWriter(PLACES).apply { lineItem { write(values) } }.toByteArray().decodeToString()
        assertEquals("- $expected\n", file)

        for (line in listOf(
            expected,
            "hole 1,-2.5 locked id $id count 1099511627776 shape long-slot turned 22.5 span front inner3 size 0.3",
        )) {
            val back = reader(line).read(LineValues(Hole))
            assertEquals(Point(1_000_000, -2_500_000), back[Hole.at])
            assertEquals(300_000, back[Hole.size])
            assertEquals(Layer.FRONT_COPPER to Layer.inner(3), back[Hole.span])
            assertEquals(22.5, back[Hole.turned]?.degrees)
            assertEquals(Shape.LONG_SLOT, back[Hole.shape])
            assertEquals(1L shl 40, back[Hole.count])
            assertEquals(id, back[Hole.id])
            assertTrue(Hole.isLocked in back)
        }
        assertFalse(Hole.isLocked in reader("hole 1,2").read(values))
        assertEquals(
            "hole place [size length] [span layer layer] [turned degrees] [shape round|long-slot] [count whole number] [locked] [id id]",
            Hole.usage,
        )
    }

    @Test
    fun aRunEndsInItsPlaces() {
        val line = reader("back locked 1,2 ~3,4 5,6")
        assertTrue(Path.isLocked in line.read(LineValues(Path)))
        assertEquals(Point(1_000_000, 2_000_000), line.point())
        assertTrue(line.skipMark('~'))
        line.point()
        assertFalse(line.skipMark('~'))
        line.point()
        line.finish()
    }

    @Test
    fun faultsSayWhatWasExpected() {
        fun faultOf(line: String) = assertFailsWith<YamlError> { reader(line).read(LineValues(Hole)) }.reason
        assertTrue(faultOf("hole 1,2 depth 3").startsWith("'depth' is not understood here. The line is: hole place [size length]"))
        assertEquals("'size' is here twice", faultOf("hole 1,2 size 3 size 3"))
        assertEquals("'top' is no layer", faultOf("hole 1,2 span top back"))
        assertEquals("'square' is not understood here. It can be round, long-slot", faultOf("hole 1,2 shape square"))
        assertEquals("There should be 'hole'", faultOf("via 1,2"))
        assertEquals("There should be a place, as 10,20", faultOf("hole 1"))
        assertEquals("There should be a number", faultOf("hole 1,2 size x"))
        assertEquals("The line ends too early", faultOf("hole 1,2 span front"))
        assertEquals("A word goes on where it should end", faultOf("hole 1,2 size 3mm"))
    }

    @Test
    fun everyLayerHasAWord() {
        for (layer in (0 until Layer.COUNT).map(::Layer).filter { it.isOnBoard } + Layer.UNDEFINED) {
            assertEquals(layer, LayerWords.find(LayerWords.of(layer)), layer.toString())
        }
        assertEquals("user45", LayerWords.of(Layer.user(45)))
        assertEquals("inner30", LayerWords.of(Layer.IN_30))
    }
}
