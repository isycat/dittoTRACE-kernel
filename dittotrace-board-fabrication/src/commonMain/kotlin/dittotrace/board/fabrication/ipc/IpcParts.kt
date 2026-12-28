package dittotrace.board.fabrication.ipc

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Pad
import dittotrace.board.TurnOver
import dittotrace.board.fabrication.drawings
import dittotrace.board.flipped
import dittotrace.board.renewed
import dittotrace.board.view.FootprintForm
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.abs

/** The name of the pin that [pad], the one with this [index] in its footprint, stands for. */
internal fun IpcDesk.pinName(pad: Pad, index: Int): String = names.legal(
    when {
        pad.kind == Pad.Kind.HOLE -> "NPTH$index"
        pad.number.isEmpty() -> "PAD$index"
        else -> pad.number
    },
)

/** The footprints of the board, each of which the file has once however many parts have it. */
internal class IpcPackages(private val desk: IpcDesk, private val shapes: IpcShapes) {
    private val measure = desk.measure
    private val drawings = IpcDrawings(desk, shapes)
    private val names = HashMap<Any, String>()
    private val given = HashMap<Int, String>()
    val nodes = ArrayList<IpcNode>()

    /** The name of the package of [part]. */
    fun of(part: FootprintItem): String = given.getOrPut(part.key.handle) {
        val own = if (part.item.isOnBack) {
            part.item.flipped(Point.ZERO, TurnOver(Flip.TOP_BOTTOM, desk.board.layers.copperCount))
        } else {
            part.item
        }
        val upright = own.copy(transform = own.transform.copy(offset = Point.ZERO, rotation = Angle.ZERO))
        // The name is taken even where the package is there already, so that names do not depend on the order of the parts.
        val name = desk.names.of("${upright.source.name}_${names.size + 1}")
        names.getOrPut(key(upright)) {
            if (desk.plan.listsPackages) {
                nodes +=
                    describe(FootprintItem(part.key, upright, FootprintForm(upright, desk.facts.view.texts)), name)
            }
            name
        }
    }

    /** What footprints that count as the same have in common. */
    private fun key(footprint: Footprint): Any {
        val drawings = footprint.drawings.map { it.renewed { Uuid.NIL }.simplified() }
        val pads = footprint.pads.map {
            // Turning over a pad that is not turned makes an angle of -0, which is not equal to 0.
            val angle = if (it.angle.isZero) Angle.ZERO else it.angle.normalized()
            val shape = it.copy(id = Uuid.NIL, angle = angle, isLocked = false, zoneLayers = null)
            shape.copy(net = 0, pinName = "", pinType = "", properties = emptyMap())
        }
        return drawings.groupingBy { it }.eachCount() to pads
    }

    /** The drawing without what makes no other package: from which end a line is drawn, and how a text is turned to be read. */
    private fun BoardDrawing.simplified() = when (this) {
        is BoardText -> copy(drawn = null, content = content.copy(format = content.format.copy(angle = Angle.ZERO)))
        is BoardShape -> copy(graphic = graphic.copy(figure = graphic.figure.fromFirst()))
        is BoardTextBox -> copy(drawn = null)
        else -> this
    }

    private fun Figure.fromFirst() = if (this is Figure.Segment && end < start) Figure.Segment(end, start) else this

    private fun describe(part: FootprintItem, name: String): IpcNode {
        val footprint = part.item
        val node = IpcNode("Package").set("name", name).set("type", "OTHER")
        node.set("pinOne", FIRST_PINS.firstOrNull { pin -> footprint.pads.any { it.number == pin } } ?: "UNKNOWN")
        val first = listOf("1", "A1").firstNotNullOfOrNull { pin -> part.pads.find { it.item.number == pin } }
        if (first != null && footprint.pads.size >= 2) {
            node.set("pinOneOrientation", side(first.placed.at, part.form.box))
        } else {
            node.set("pinOneOrientation", "OTHER").set("comment", "Pin 1 orientation could not be determined")
        }
        val courtyard = shapes.outline(part.form.frontCourtyard.area) ?: shapes.outline(PolygonSet(part.form.hull()))
        courtyard?.let(node::add)
        node.add(IpcNode("PickupPoint").at(Point.ZERO, measure))
        node.addDrawings(part, "SilkScreen", Layer.FRONT_SILK)
        node.addDrawings(part, "AssemblyDrawing", Layer.FRONT_FABRICATION)
        node.addPins(part)
        if (desk.options.isRevisionB) return node
        val other = IpcNode("OtherSideView")
        shapes.outline(part.form.backCourtyard.area)?.let(other::add)
        other.addDrawings(part, "SilkScreen", Layer.BACK_SILK)
        other.addDrawings(part, "AssemblyDrawing", Layer.BACK_FABRICATION)
        if (other.children.isNotEmpty()) node.add(other)
        return node
    }

    /** Where in [box] something at [at] is, as the format says it. */
    private fun side(at: Point, box: Box): String {
        val x = at.x - ((box.left.toLong() + box.right) / 2).toInt()
        val y = at.y - ((box.top.toLong() + box.bottom) / 2).toInt()
        val isCentral = abs(x) <= box.width / NEAR
        val isLevel = abs(y) <= box.height / NEAR
        val height = if (y < 0) "UPPER" else "LOWER"
        val hand = if (x < 0) "LEFT" else "RIGHT"
        return when {
            isCentral && isLevel -> "CENTER"
            isCentral -> "${height}_CENTER"
            isLevel -> hand
            else -> "${height}_$hand"
        }
    }

    /** Adds all that [part] draws on [layer]. What has a place of its own is marked on its own, and the rest together. */
    private fun IpcNode.addDrawings(part: FootprintItem, name: String, layer: Layer) {
        val items = part.drawings.filter { layer in it.layers }
        val drawn = items.mapNotNull { drawings.of(it, isNamed = false) }
        if (drawn.isEmpty()) return
        val node = add(name)
        if (name == "AssemblyDrawing") {
            val box = items.fold(Box.EMPTY) { box, item -> box.merged(item.box) }
            shapes.outline(PolygonSet(box))?.let(node::add)
        }
        val (loose, placed) = drawn.partition { it.at == Point.ZERO }
        shapes.together(loose.flatMap { if (it.node.name == "UserSpecial") it.node.children else listOf(it.node) })
            ?.let { node.add("Marking", "markingUsage" to "NONE").add(it) }
        for (drawing in placed) {
            val marking = node.add("Marking", "markingUsage" to "NONE")
            marking.add(IpcNode("Location").at(drawing.at, measure))
            marking.add(drawing.node)
        }
    }

    private fun IpcNode.addPins(part: FootprintItem) {
        val listed = HashSet<String>()
        part.pads.forEachIndexed { index, pad ->
            val name = desk.pinName(pad.item, index)
            if (listed.add(name)) add(pin(pad, name))
        }
    }

    private fun pin(pad: PadItem, name: String): IpcNode {
        val own = pad.item
        val electric = when {
            own.kind == Pad.Kind.HOLE -> "MECHANICAL"
            own.layers.copper.isNotEmpty() -> "ELECTRICAL"
            else -> "UNDEFINED"
        }
        val node = IpcNode("Pin").set("number", name).set("electricalType", electric).set("type", if (own.hasHole) "THRU" else "SURFACE")
        val layer = mainLayer(own)
        if (!pad.placed.angle.isZero) node.add("Xform", "rotation" to measure.number(pad.placed.angle.normalized().degrees))
        node.add(IpcNode("Location").at(pad.placed.center(layer), measure))
        node.add(shapes.pad(pad.placed, layer, isStandard = true) ?: IpcNode("Circle").set("diameter", measure.length(0)))
        return node
    }

    /** The layer that a pad is first of all on. */
    private fun mainLayer(pad: Pad): Layer = when {
        pad.kind == Pad.Kind.PLATED_HOLE || pad.kind == Pad.Kind.HOLE -> pad.layers.firstOrNull() ?: Layer.FRONT_COPPER
        Layer.BACK_COPPER in pad.layers && Layer.FRONT_COPPER !in pad.layers -> Layer.BACK_COPPER
        else -> Layer.FRONT_COPPER
    }

    private companion object {
        /** How much of the box of a part counts as its middle: one part in so many on each side. */
        const val NEAR = 20
        val FIRST_PINS = listOf("1", "A1", "A", "a", "a1", "Anode", "ANODE")
    }
}

/** The parts of the board, and what each of them is. */
internal class IpcParts(private val desk: IpcDesk, private val packages: IpcPackages, private val names: IpcPartNames) {
    private val measure = desk.measure
    private val fields = desk.options.partFields

    /** What the parts list calls a part. */
    private val numbers = HashMap<Int, String>()

    fun number(part: FootprintItem): String = numbers.getOrPut(part.key.handle) {
        val source = part.item.source
        desk.fieldText(part, fields.number).ifEmpty { "${source.library}_${source.name}_${desk.fieldText(part, FootprintField.VALUE)}" }
    }

    fun addComponents(step: IpcNode) {
        for (part in desk.footprints) step.add(component(part))
    }

    private fun component(part: FootprintItem): IpcNode {
        val footprint = part.item
        val node = IpcNode("Component")
        if (desk.plan.namesComponents) node.set("refDes", names.of(part))
        if (desk.plan.linksPackages) node.set("packageRef", packages.of(part))
        val mounting = when (footprint.mounting) {
            Footprint.Mounting.SURFACE -> "SMT"
            Footprint.Mounting.THROUGH_HOLE -> "THMT"
            else -> "OTHER"
        }
        node.set("part", desk.names.of(number(part), IpcNames.PART))
        node.set("layerRef", desk.layerNames.getValue(footprint.layer)).set("mountType", mounting)
        val turn = footprint.transform.rotation
        val angle = (if (footprint.isOnBack) -turn - Angle.HALF else turn).normalized()
        if (footprint.isOnBack || !turn.isZero) {
            val xform = node.add("Xform")
            if (!angle.isZero) xform.set("rotation", measure.number(angle.degrees, places = 2))
            if (footprint.isOnBack) xform.set("mirror", "true")
        }
        node.add(IpcNode("Location").at(footprint.at, measure))
        return node
    }
}

/** What the field called [name] of [part] says in the variant that is exported. */
internal fun IpcDesk.fieldText(part: FootprintItem, name: String): String =
    if (name.isEmpty()) "" else part.item.field(name)?.let { facts.view.texts.shown(part.item, it) }.orEmpty()
