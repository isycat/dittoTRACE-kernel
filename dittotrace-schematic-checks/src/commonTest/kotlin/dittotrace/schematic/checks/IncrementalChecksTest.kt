package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.Severity
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.work.Stopped
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IncrementalChecksTest {
    private fun Random.changed(item: SchematicItem): SchematicItem? {
        val by = Point(nextInt(-2, 3) * 12700, nextInt(-2, 3) * 12700)
        return when (item) {
            is Line -> if (nextInt(4) == 0) null else item.copy(end = item.end + by)
            is Label -> if (nextBoolean()) {
                item.copy(at = item.at + by)
            } else {
                item.copy(
                    content = item.content.copy(text = "L${nextInt(5)}"),
                )
            }
            is Symbol -> when (nextInt(4)) {
                0 -> null
                1 -> item.withText(FieldKind.FOOTPRINT, "F:${nextInt(3)}")
                2 -> item.copy(instances = item.instances.map { it.copy(reference = "U${nextInt(9)}") })
                else -> item.copy(at = item.at + by)
            }
            else -> null
        }
    }

    @Test
    fun editsLeaveWhatANewStartFinds() {
        for (name in listOf(
            "issue23840/BusAndVectors",
            "legacy_hierarchy/legacy_hierarchy",
            "hierarchy_driver_ranking/hierarchy_driver_ranking",
        )) {
            val project = kicadProject(name)
            project.settings = CheckSettings(Check.entries.associateWith { Severity.ERROR })
            val random = Random(7)
            repeat(40) { step ->
                val place = project.schematic.hierarchy.places.random(random)
                val item =
                    project.items<SchematicItem>(place).filter { it is Line || it is Label || it is Symbol }.randomOrNull(random)
                        ?: return@repeat
                project.edit(place, item.id) { random.changed(it) }
                if (step % 3 > 0) return@repeat
                assertEquals(project.findAnew().sort(), project.find().sort(), "$name after step $step")
            }
        }
    }

    /** Without the numbers that tell nets of one name apart, which depend on the edits before. */
    private fun List<Violation>.sort() = map { it.copy(text = it.text.replace(Regex("_\\d+"), "")).toString() }.sorted()

    @Test
    fun anEditIsCheckedWithoutTheRestOfTheDesign() {
        val project = kicadProject("netlists/video/video")
        project.find()
        val work = project.checks.work
        val places = project.schematic.hierarchy.places.size
        assertEquals(places, work.checkedSheets)
        val nets = work.checkedNets
        val leaf = project.schematic.hierarchy.places.last()
        project.add(leaf, wire(Point(9000000, 9000000), Point(9100000, 9000000)))
        assertTrue(project.find().any { it.check == Check.WIRES_LOOSE && it.sheet == leaf.path })
        assertTrue(work.checkedSheets - places <= 2, "${work.checkedSheets - places} of $places sheets")
        assertTrue(work.checkedNets - nets < nets, "${work.checkedNets - nets} of $nets nets")
        val sheets = work.checkedSheets
        project.find()
        assertEquals(sheets, work.checkedSheets)
    }

    @Test
    fun aCheckThatIsStoppedLeavesTheNextOneRight() {
        val project = kicadProject("netlists/video/video")
        val expected = project.findAnew().sort()
        for (patience in listOf(0, 3, 20, 200)) {
            project.find()
            // Settings that differ make the check start anew, so that it can be stopped anywhere.
            val others = only(Check.WIRES_LOOSE)
            var asked = 0
            assertFailsWith<Stopped> {
                project.checks.check(project.schematic, project.nets, others, stop = { asked++ >= patience })
            }
            assertEquals(expected, project.find().sort(), "after $patience")
        }
    }

    @Test
    fun aCheckTellsHowFarItIs() {
        val project = kicadProject("netlists/video/video")
        val heard = ArrayList<Double>()
        project.checks.check(project.schematic, project.nets, progress = { heard += it })
        assertEquals(heard.sorted(), heard)
        assertTrue(heard.size > 20)
        assertEquals(1.0, heard.last())
    }
}
