package dittotrace.schematic.connectivity

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.StackedPins
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TopSheet
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal const val DATA = "qa/data/eeschema"

/** Loads one of the schematics that KiCad's own tests use. */
internal fun kicadSchematic(name: String): Schematic =
    checkNotNull(loadSchematicProject("$DATA/$name.kicad_sch") { path -> runCatching { kicadFile(path) }.getOrNull() }).schematic

internal object StoppedClock : Surroundings {
    override fun now(): Long = 1_700_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.5
}

internal fun netsOf(schematic: Schematic, variant: String = ""): Nets = Connectivity(StoppedClock).update(schematic, variant)

/** The pins of parts on each net, as `U1.3`, by the name of the net. */
internal fun Nets.pinsByNet(schematic: Schematic): Map<String, Set<String>> {
    val symbols = PlacedSymbols(schematic)
    val nets = HashMap<String, MutableSet<String>>()
    for (at in schematic.hierarchy.places) {
        val sheet = sheet(at.path) ?: continue
        sheet.wiring.items.forEachIndexed { i, item ->
            val pin = item.pin ?: return@forEachIndexed
            val part = PlacedSymbol(at, pin.symbol)
            val reference = symbols.reference(part, withUnit = false)
            if (reference.startsWith("#") || symbols.attributes(part).isExcludedFromBoard) return@forEachIndexed
            val pins = nets.getOrPut(this[sheet.netOf(sheet.wiring.islandOf(i))].name) { HashSet() }
            StackedPins.parse(pin.number).expanded().mapTo(pins) { "$reference.$it" }
        }
    }
    return nets
}

/** A schematic that is edited, with its nets kept up to date. */
internal class Edited(start: Schematic) {
    val connectivity = Connectivity(StoppedClock)
    var schematic = start
        private set
    var nets = connectivity.update(start)
        private set

    /** Puts what [change] makes of each item in its place, or takes it away where that is null. */
    fun edit(change: (SchematicItem) -> SchematicItem?): Nets {
        val files = schematic.files.filter { (_, file) -> file.items.items.any { change(it) !== it } }
        return files.entries.fold(schematic) { all, (path, file) ->
            all.withFile(
                path,
                file.copy(
                    items = file.items.edited {
                        file.items.forEach { handle, item ->
                            val changed = change(item)
                            if (changed == null) {
                                remove(handle)
                            } else if (changed !== item) {
                                set(handle, changed)
                            }
                        }
                    },
                ),
            )
        }.let(::set)
    }

    fun edit(id: Uuid, change: (SchematicItem) -> SchematicItem?): Nets = edit { if (it.id == id) change(it) else it }

    fun add(path: String, item: SchematicItem): Nets =
        set(schematic.withFile(path, schematic.files.getValue(path).let { file -> file.copy(items = file.items.edited { add(item) }) }))

    fun set(changed: Schematic): Nets {
        schematic = changed
        nets = connectivity.update(changed)
        return nets
    }

    /** Compares the nets with those that a fresh start finds. */
    fun check(message: String = "") {
        val fresh = netsOf(schematic)
        assertEquals(fresh.parts(schematic), nets.parts(schematic), message)
        nets.checkWhole()
        assertEquals(fresh.all.size, nets.all.size, message)
    }

    fun checkNames(message: String = "") {
        check(message)
        assertEquals(netsOf(schematic).names, nets.names, message)
    }
}

/** For each thing on each sheet what does not depend on what the nets were called before. */
private fun Nets.parts(schematic: Schematic): Map<String, List<Any?>> {
    val first = HashMap<Int, String>()
    val parts = LinkedHashMap<String, List<Any?>>()
    for (at in schematic.hierarchy.places) {
        val sheet = sheet(at.path) ?: continue
        sheet.wiring.items.forEachIndexed { i, item ->
            val net = this[sheet.netOf(sheet.wiring.islandOf(i))]
            val thing = "${at.path} ${item.id}"
            val group = first.getOrPut(net.id) { thing }
            val claim = net.claim?.let { listOf(it.source, it.fullName, it.item.id) }
            val members = net.members.map { this[it].claim?.fullName }
            parts[thing] = listOf(group, claim, net.netClasses, net.isBus, members, net.buses.size, sheet.wiring.isAnyEndLoose(i))
        }
    }
    return parts
}

/** Sees that names are apart, and that sheets and buses know the nets there are. */
private fun Nets.checkWhole() {
    val names = all.items.map { it.name }.filter { it.isNotEmpty() }
    assertEquals(names.size, names.toSet().size)
    all.forEach { id, net ->
        assertEquals(id, net.id)
        for (subnet in net.subnets) assertEquals(id, sheet(subnet.place.path)?.netOf(subnet.id.id))
        for (member in net.members) assertTrue(id in this[member].buses)
        for (bus in net.buses) assertTrue(id in this[bus].members || id in this[bus].otherMembers)
    }
}

internal inline fun <reified T : SchematicItem> Schematic.items(): List<T> = files.values.flatMap { it.items.items }.filterIsInstance<T>()

internal fun label(text: String, at: Point, kind: Label.Kind = Label.Kind.LOCAL): Label =
    Label(Uuid.random(), kind, StyledText(text, TextFormat(Point(12700, 12700))), at)

internal fun wire(start: Point, end: Point, kind: Line.Kind = Line.Kind.WIRE): Line = Line(Uuid.random(), kind, start, end)

/** A symbol of [pins] that is called [reference], where pins that count as one are in [joined]. */
internal class TestPart(
    reference: String,
    at: Point,
    vararg pins: LibraryPin,
    power: PowerScope? = null,
    joined: List<Set<String>> = emptyList(),
    joinsPinsOfOneNumber: Boolean = false,
) {
    val library = LibrarySymbol(
        LibraryId("", reference),
        items = pins.toList(),
        power = power,
        joinedPins = joined,
        joinsPinsOfOneNumber = joinsPinsOfOneNumber,
    )
    val symbol = Symbol(
        Uuid.random(),
        library.id,
        at = at,
        fields = listOf(field(FieldKind.REFERENCE, reference), field(FieldKind.VALUE, reference)),
    )

    private fun field(kind: FieldKind, text: String) = Field(kind, kind.name, StyledText(text, TextFormat(Point(12700, 12700))))
}

/** A schematic of the top sheets [files], each a name with what is on the sheet: items and parts. */
internal fun schematicOf(vararg files: Pair<String, List<Any>>): Schematic {
    val tops = files.map { (name, _) -> TopSheet(Uuid.random(), name) }
    val sheets = files.zip(tops) { (name, all), top ->
        val parts = all.filterIsInstance<TestPart>()
        val placed = parts.map {
            it.symbol.copy(
                instances = listOf(SymbolInstance(UuidPath(listOf(top.id)), it.symbol.field(FieldKind.REFERENCE)?.text.orEmpty())),
            )
        }
        name to SheetFile(
            Uuid.random(),
            symbols = parts.associate { it.symbol.libraryName to it.library },
            items = Table.of(all.filterIsInstance<SchematicItem>() + placed),
        )
    }
    return Schematic(sheets.toMap(), tops)
}

internal fun schematicOf(vararg all: Any): Schematic = schematicOf("a" to all.toList())

/** The names of the nets of all pins, by reference and number as in `U1.3`. */
internal fun Nets.netsOfPins(schematic: Schematic): Map<String, String> {
    val symbols = PlacedSymbols(schematic)
    val nets = HashMap<String, String>()
    for (at in schematic.hierarchy.places) {
        val sheet = sheet(at.path) ?: continue
        sheet.wiring.items.forEachIndexed { i, item ->
            val pin = item.pin ?: return@forEachIndexed
            val reference = symbols.reference(PlacedSymbol(at, pin.symbol), withUnit = false)
            nets["$reference.${pin.number}"] = this[sheet.netOf(sheet.wiring.islandOf(i))].name
        }
    }
    return nets
}
