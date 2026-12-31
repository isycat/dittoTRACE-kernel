package dittotrace.schematic.files

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.Group
import dittotrace.schematic.Label
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.moved
import dittotrace.schematic.turned
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Moves and turns of every kind of item, which come back to where they started. */
class TurningTest {
    private val items: List<SchematicItem> by lazy {
        listOf(
            "api_kitchen_sink",
            "netlists/hierarchy_aliases/hierarchy_aliases",
            "netlists/hierarchical_component_classes/hierarchical_component_classes",
        ).flatMap { name -> kicadSchematic(name).files.values.flatMap { it.items.items } }.filter { it !is Group }.map { it.unplaced() }
    }
    private val points = listOf(Point.ZERO, Point(10000, 20000), Point(-30000, 50000), Point(70000, -10000))

    /** The item with fields that stay as they are when it turns. */
    private fun SchematicItem.unplaced(): SchematicItem = when (this) {
        is Label -> copy(areFieldsAutoplaced = false)
        is Sheet -> copy(areFieldsAutoplaced = false)
        else -> this
    }

    private fun check(by: SymbolOrientation, times: Int) {
        for (item in items) {
            for (center in points) {
                val first = item.turned(by, center, STYLE)
                assertNotEquals(item, first)
                val last = (1..<times).fold(first) { turned, _ -> turned.turned(by, center, STYLE) }
                assertEquals(item, last, "$by about $center")
            }
        }
    }

    @Test
    fun moveThereAndBack() {
        val kinds = items.mapTo(HashSet<KClass<*>>()) { it::class }
        assertTrue(kinds.size == 13, "$kinds")
        for (item in items) for (by in points) assertEquals(item, item.moved(by).moved(-by))
        assertEquals(items.size, items.map { it.id }.toSet<Uuid>().size)
    }

    @Test
    fun rotate() = check(SymbolOrientation.ofQuarters(1), 4)

    @Test
    fun mirrorHorizontally() = check(SymbolOrientation.MIRROR_Y, 2)

    @Test
    fun mirrorVertically() = check(SymbolOrientation.MIRROR_X, 2)

    private companion object {
        val STYLE = DrawingStyle()
    }
}
