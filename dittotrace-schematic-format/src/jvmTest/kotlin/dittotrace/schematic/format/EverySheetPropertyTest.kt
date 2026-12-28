package dittotrace.schematic.format

import dittotrace.drawing.Figure
import dittotrace.model.LibraryId
import dittotrace.schematic.AreaInstance
import dittotrace.schematic.Attributes
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.Variant
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.files.saveSheet
import dittotrace.schematic.mapItems
import dittotrace.testkit.Variations
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.test.Test
import kotlin.test.assertEquals

/** Sets every property of items on sheets, and of the symbols in them, to other values, one at a time. */
class EverySheetPropertyTest {
    private val variations = Variations()
    private val met = ConcurrentHashMap.newKeySet<String>()
    private val told = ConcurrentHashMap.newKeySet<String>()
    private val lost = ConcurrentSkipListMap<String, String>()

    @Test
    fun everyPropertyOfEveryItemIsKept() {
        val files = File("../build/kicad").walk().filter { it.extension == "kicad_sch" && it.length() < LARGE }
        val schematics = files.sortedBy { it.length() }.toList().mapNotNull { runCatching { read(it) }.getOrNull()?.withRareThings() }
        for (schematic in schematics) schematic.files.values.forEach { file -> file.items.forEach { _, item -> variations.learn(item) } }
        for (name in variations.unknown) if (name.endsWith(".properties")) variations.learn(name, mapOf("note" to Variations.TEXT))
        variations.learn("Group.source", LibraryId("library", "block"))
        variations.learn("PinMapChoice.edits", mapOf("1" to Variations.TEXT))
        variations.learn("SheetInstance.variants", VARIANTS)
        samplesOf(schematics).parallelStream().forEach { (schematic, path, handle) -> vary(schematic, path, handle) }
        assertEquals("", lost.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        assertEquals(emptySet(), variations.unknown, "without a value to try")
        assertEquals(NOT_KEPT, (met - told).toSortedSet(), "without a trace in a file")
    }

    /** Items that have something which none before them has: the schematic, the path of the file and the handle of each. */
    private fun samplesOf(schematics: List<Schematic>): List<Triple<Schematic, String, Int>> {
        val covered = HashSet<String>()
        val samples = ArrayList<Triple<Schematic, String, Int>>()
        for ((schematic, path) in schematics.flatMap { schematic -> schematic.files.keys.map { schematic to it } }) {
            schematic.files.getValue(path).items.forEach { handle, item ->
                val features = variations.features(item).map { "${item::class.simpleName} $it" }
                if (covered.addAll(features)) samples += Triple(schematic, path, handle)
            }
        }
        return samples
    }

    private fun read(file: File): Schematic? =
        loadSchematicProject(file.name) { path -> File(file.parentFile, path).takeIf { it.isFile }?.readBytes() }?.schematic

    /** This where rule areas differ in variants of the design and symbols choose a map of their pins, as none do in KiCad's schematics. */
    private fun Schematic.withRareThings(): Schematic = withFiles(
        files.mapValues { (path, file) ->
            val place = hierarchy.showing(path).firstOrNull() ?: return@mapValues file
            val instances = listOf(AreaInstance(place.path, settings.project, VARIANTS))
            file.mapItems {
                when (it) {
                    is RuleArea -> it.copy(instances = instances)
                    is Symbol -> if (it.unit > 1) it.copy(pinMap = PinMapChoice(PinMapChoice.Mode.NAMED_MAP, "map")) else it
                    else -> it
                }
            }
        },
    )

    /** Tries all that the item at [handle] of the file at [path] can become, with nothing beside it. */
    private fun vary(schematic: Schematic, path: String, handle: Int) {
        val file = schematic.files.getValue(path)
        val item = file.items[handle]
        val kept = if (item is Group) item.members + item.id else setOf(item.id)
        val alone = file.copy(items = file.items.edited { file.items.forEach { at, other -> if (other.id !in kept) remove(at) } })
        val plain = schematic.withFile(path, alone)
        val plainText = saveSheet(plain, path)
        val plainItems = itemsOf(plain, path)
        for (variation in variations.of(item)) {
            val changed = plain.withFile(path, alone.copy(items = alone.items.edited { set(handle, variation.value as SchematicItem) }))
            val written = runCatching { saveSheet(changed, path) }.getOrNull() ?: continue
            met += variation.property
            val isTold = variation.property in told || !written.contentEquals(plainText) || itemsOf(changed, path) != plainItems
            if (isTold) told += variation.property
            val result = runCatching { lostOf(changed, path, written) }.getOrElse { "$it" }
            val isSenseless = variation.property in SENSELESS || (variation.property in ENDS && item.isClosed)
            if (result.isNotEmpty() && !isSenseless) lost.getOrPut(variation.property) { "${item::class.simpleName}: $result" }
        }
    }

    private fun itemsOf(schematic: Schematic, path: String): List<SchematicItem>? =
        runCatching { saved(schematic).files.getValue(path).items.items }.getOrNull()

    /** What is lost of [schematic], after what KiCad's files do not tell either. */
    private fun lostOf(schematic: Schematic, path: String, written: ByteArray): String {
        saved(schematic)
        val top = schematic.tops.first().file
        val normal = loadSchematicProject(top) { file ->
            if (file == path) written else schematic.files[file]?.let { saveSheet(schematic, file) }
        }?.schematic ?: return ""
        val (before, after) = differences(normal, saved(normal))[path]?.toList()?.map(::linesOf) ?: return ""
        return ((before - after).map { "- $it" } + (after - before).map { "+ $it" }).take(MOST_SHOWN).joinToString(" ")
    }

    private val SchematicItem.isClosed: Boolean
        get() = this is RuleArea ||
            (this is Drawing && graphic.figure.let { it !is Figure.Segment && it !is Figure.Arc && it !is Figure.Bezier })

    private fun linesOf(items: List<String>) = items.flatMap { it.lines() }.mapTo(LinkedHashSet()) { it.trim() }

    private companion object {
        val VARIANTS = mapOf("variant" to Variant(Attributes(isNotFitted = true), mapOf("Value" to "2k")))
        const val LARGE = 150_000
        const val MOST_SHOWN = 8

        val PLACES = listOf(
            "AreaInstance.path",
            "AreaInstance.project",
            "RuleArea.instances",
            "SheetInstance.path",
            "Uuid.high",
            "Uuid.low",
            "UuidPath.steps",
        )

        /** Properties whose other values here make no sense, and what is odd about them. */
        val SENSELESS = mapOf(
            "Graphic.figure" to "a rule area has to be a polygon",
            "Field.name" to "the first field of an item has the name of its kind",
            "TextTable.cells" to "a cell is missing",
            "TextTable.columnWidths" to "a column has no cells",
            "TextTable.rowHeights" to "a row has no cells",
        ) + PLACES.associateWith { "there is no such sheet in this project" }

        /** What a closed shape does not have. */
        val ENDS = setOf("Graphic.startEnding", "Graphic.endEnding", "LineEnding.style")

        /** Properties that follow from others, or that no file has. */
        val NOT_KEPT = sortedSetOf("Arc.center", "Symbol.unit")
    }
}
