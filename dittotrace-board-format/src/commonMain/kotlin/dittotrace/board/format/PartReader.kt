package dittotrace.board.format

import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintOverrides
import dittotrace.board.FootprintVariant
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PartUnit
import dittotrace.board.SchematicOrigin
import dittotrace.board.TurnOver
import dittotrace.board.renewed
import dittotrace.board.withOwnItemsFlipped
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.lined
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.only
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.id
import dittotrace.yaml.read

/** Reads the parts of a board, whose footprints are on the [shelves]. */
internal class PartReader(
    private val nets: Nets.Editor,
    private val ids: GivenIds,
    private val shelves: BoardShelves,
    private val copperLayers: Int,
) {
    private val place = LineValues(PlaceForm)
    private val look = LineValues(PartTextForm)
    private val sheets = HashMap<UuidPath, SchematicOrigin>()

    /** The parts in the order of the file, each with the name of its footprint file. */
    val parts = ArrayList<Pair<Footprint, String>>()

    fun readSheets(node: YamlNode) = node.items { sheet ->
        var origin = SchematicOrigin()
        sheet.entries { key, entry ->
            origin = when (key) {
                "sheet" -> origin.copy(sheetName = entry.text())
                "path" -> origin.copy(path = entry.path())
                "file" -> origin.copy(sheetFile = entry.text())
                else -> entry.unknown(key)
            }
        }
        sheets[origin.path] = origin
    }

    fun read(node: YamlNode) = node.items { item -> parts += Part(item).read() }

    /** What the file says that parts were before, by their ids. */
    val was = HashMap<Uuid, YamlNode>()

    private inner class Part(private val node: YamlNode) {
        private var reference = ""
        private var id: Uuid? = null
        private var origin = SchematicOrigin()
        private var sheetName: String? = null
        private var sheetFile: String? = null
        private var name = ""
        private var transform = Transform()
        private var isOnBack = false
        private var isLocked = false
        private var isPlaced = false
        private var classes = emptyList<String>()
        private val attributes = HashSet<Footprint.Attribute>()
        private var overrides = FootprintOverrides()
        private var values = emptyMap<String, String>()
        private var texts: YamlNode? = null
        private var pads: YamlNode? = null
        private var earlier: YamlNode? = null
        private var copper = emptyList<Int>()
        private var variants = emptyMap<String, FootprintVariant>()
        private var notes = emptyMap<String, String>()

        fun read(): Pair<Footprint, String> {
            node.entries { key, entry -> if (!headPart(key, entry) && !otherPart(key, entry)) entry.unknown(key) }
            val file = shelves.footprints.find(name) ?: node.fail("There is no footprint '$name' in this project")
            if (id == null && origin.path.steps.isEmpty()) node.fail("A part needs the path of its symbol, or an id")
            val own = ids.unique(id ?: origin.path.steps.fold(IdMixer(IdMixer.Kind.PART)) { mixer, step -> mixer.add(step) }.id())
            earlier?.let { was[own] = it }
            val seen = file.contents.renewed { IdMixer(IdMixer.Kind.PART_ITEM).add(own).add(it).id() }
            val part = seen.copy(
                id = own,
                transform = transform,
                fields = fields(own, file),
                pads = pads?.let { connected(seen.pads, file, it) } ?: seen.pads,
                drawings = if (copper.isEmpty()) seen.drawings else seen.drawings.connected(),
                zones = if (copper.isEmpty()) seen.zones else seen.connectedZones(),
                origin = originOnSheet(),
                componentClasses = classes,
                overrides = overrides,
                attributes = seen.attributes + attributes,
                variants = variants,
                isPlaced = isPlaced,
                isLocked = isLocked,
                properties = notes,
            )
            return (if (isOnBack) part.withOwnItemsFlipped(TurnOver(Flip.TOP_BOTTOM, copperLayers)) else part) to name
        }

        private fun originOnSheet(): SchematicOrigin {
            val hasSymbol = origin.path.steps.isNotEmpty()
            val sheet = sheets[origin.sheet].takeIf { hasSymbol }
            val known = shelves.sheets[origin.sheet].takeIf { hasSymbol }
            return origin.copy(
                sheetName = sheetName ?: sheet?.sheetName.orEmpty(),
                sheetFile = known ?: sheetFile ?: sheet?.sheetFile.orEmpty(),
            )
        }

        private fun headPart(key: String, entry: YamlNode): Boolean {
            when (key) {
                "part" -> reference = entry.text()
                "id" -> id = entry.only { id() }
                "symbol" -> origin = origin.copy(path = entry.path())
                "sheet" -> sheetName = entry.text()
                "sheet file" -> sheetFile = entry.text()
                "suits" -> origin = origin.copy(filters = entry.text())
                "units" -> origin = origin.copy(units = entry.map { it.texts() }.map { (name, pins) -> PartUnit(name, pins) })
                "footprint" -> name = entry.text()
                "at" -> readPlace(entry)
                else -> return false
            }
            return true
        }

        private fun otherPart(key: String, entry: YamlNode): Boolean {
            when (key) {
                "not fitted" -> if (entry.flag()) attributes += Footprint.Attribute.NOT_FITTED
                "leaves out" -> entry.texts().mapTo(attributes) { LEFT_OUT[it] ?: entry.fail("A part can't be left out of '$it'") }
                "classes" -> classes = entry.texts()
                "own rules" -> overrides = OverrideForm.read(entry)
                "fields" -> values = entry.map { it.text() }
                "texts" -> texts = entry
                "variants" -> variants = entry.map(::variant)
                "pads" -> pads = entry
                WAS -> earlier = entry
                "copper" -> copper = entry.texts().map { if (it.isEmpty()) Nets.NONE else nets.named(it) }
                NOTES -> notes = entry.notes()
                else -> return false
            }
            return true
        }

        private fun readPlace(entry: YamlNode) {
            entry.values(place)
            val (scaleX, scaleY) = place[PlaceForm.scale] ?: (1.0 to 1.0)
            transform = Transform(checkNotNull(place[PlaceForm.at]), place[PlaceForm.angle] ?: Angle.ZERO, scaleX, scaleY)
            isOnBack = PlaceForm.isOnBack in place
            isLocked = PlaceForm.isLocked in place
            isPlaced = PlaceForm.isPlaced in place
        }

        private fun fields(own: Uuid, file: FootprintFile): List<FootprintField> {
            val names = LinkedHashSet(KNOWN_FIELDS)
            names += values.keys
            val moved = HashMap<String, YamlNode>()
            texts?.entries { key, entry ->
                if (key !in names) entry.unknown(key)
                moved[key] = entry
            }
            return names.map { name ->
                val value = if (name == FootprintField.REFERENCE) reference else values[name].orEmpty()
                val id = IdMixer(IdMixer.Kind.PART_ITEM).add(own).add(name).id()
                moved[name]?.let { return@map field(name, id, value, it) }
                val usual = file.usualField(name, levelAngle(transform.rotation, isOnBack))
                val text = usual.text
                usual.copy(text = text.copy(id = id, content = text.content.copy(text = value)))
            }
        }

        private fun field(name: String, usualId: Uuid, value: String, entry: YamlNode): FootprintField {
            var face: String? = null
            var link = ""
            var notes = emptyMap<String, String>()
            entry.lined({ key, more ->
                when (key) {
                    "font" -> face = more.text()
                    "link" -> link = more.text()
                    NOTES -> notes = more.notes()
                    else -> more.unknown(key)
                }
            }) { line ->
                line.read(look)
                line.finish()
            }
            val id = look[PartTextForm.id] ?: usualId
            return FootprintField(name, look.text(PartTextForm, id, TextContent(value, face, link), notes), PartTextForm.isHidden !in look)
        }

        private fun List<dittotrace.board.BoardDrawing>.connected(): List<dittotrace.board.BoardDrawing> {
            var at = 0
            return map { if (it is BoardShape && it.layer.isCopper) it.copy(net = copper.getOrElse(at++) { Nets.NONE }) else it }
        }

        private fun Footprint.connectedZones(): List<dittotrace.board.Zone> {
            val shapes = drawings.count { it is BoardShape && it.layer.isCopper }
            return zones.mapIndexed { i, zone -> zone.copy(net = copper.getOrElse(shapes + i) { Nets.NONE }) }
        }
    }

    private fun variant(node: YamlNode): FootprintVariant {
        var variant = FootprintVariant()
        node.entries { key, entry ->
            variant = when (key) {
                "not fitted" -> variant.copy(isNotFitted = entry.flag())
                "not in parts list" -> variant.copy(isNotInBom = entry.flag())
                "not in simulation" -> variant.copy(isNotInSimulation = entry.flag())
                "not in placement" -> variant.copy(isNotInPositionFiles = entry.flag())
                "fields" -> variant.copy(fields = entry.map { it.text() })
                else -> entry.unknown(key)
            }
        }
        return variant
    }

    /** The [pads] of a part with the nets and pins that [node] gives for their numbers. */
    private fun connected(pads: List<Pad>, file: FootprintFile, node: YamlNode): List<Pad> {
        val connected = ArrayList(pads)
        node.entries { number, entry ->
            val places = file.padsByNumber[number] ?: entry.fail("There is no pad '$number' in this footprint")
            if (entry.isList) {
                var at = 0
                entry.items { item ->
                    val place = places.getOrNull(at++) ?: item.fail("There are only ${places.size} pads '$number'")
                    connected[place] = connected[place].with(pin(item))
                }
            } else {
                val pin = pin(entry)
                for (place in places) connected[place] = connected[place].with(pin)
            }
        }
        return connected
    }

    private class Pin(val net: Int, val name: String, val type: String)

    private fun Pad.with(pin: Pin) = copy(net = pin.net, pinName = pin.name, pinType = pin.type)

    private fun pin(node: YamlNode): Pin {
        if (!node.hasEntries) return Pin(net(node), "", USUAL_PIN_TYPE)
        var net = Nets.NONE
        var name = ""
        var type = USUAL_PIN_TYPE
        node.entries { key, entry ->
            when (key) {
                "net" -> net = net(entry)
                "pin" -> name = entry.text()
                "type" -> type = entry.text()
                else -> entry.unknown(key)
            }
        }
        return Pin(net, name, type)
    }

    private fun net(node: YamlNode): Int = node.text().let { if (it.isEmpty()) Nets.NONE else nets.named(it) }
}

internal fun YamlNode.path(): UuidPath {
    val steps = text().split('/').filter { it.isNotEmpty() }
    return UuidPath(steps.map { Uuid.parse(it) ?: fail("'$it' is no id") })
}
