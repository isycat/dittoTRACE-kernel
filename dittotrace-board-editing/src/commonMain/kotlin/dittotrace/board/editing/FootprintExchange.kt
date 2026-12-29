package dittotrace.board.editing

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.TurnOver
import dittotrace.board.flipped
import dittotrace.board.renewed
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.model.EmbeddedFile
import dittotrace.model.Uuid
import kotlin.random.Random

/** What a footprint takes over from the library, and what it keeps, when a new one takes its place. */
data class FootprintExchange(
    /** Whether the new footprint is put where its pads are over the old ones as well as can be. */
    val alignsPads: Boolean = false,

    /** Whether texts and fields that the new footprint does not have go away. */
    val dropsExtraTexts: Boolean = true,
    val takesTextLayers: Boolean = true,
    val takesTextStyles: Boolean = true,
    val takesTextPlaces: Boolean = true,
    val takesTexts: Boolean = true,
    val takesAttributes: Boolean = true,
    val takesOverrides: Boolean = true,
    val takesModels: Boolean = true,
    val takesScale: Boolean = false,

    /** Whether fields still say what they did, and those that the new footprint does not have stay: they are about the part. */
    val keepsFields: Boolean = false,
)

/**
 * The footprint that takes the place of this one when it is exchanged for [library]: with its id, its place, its nets and what ties
 * it to the schematic. [copperLayers] is how many the board has.
 */
fun Footprint.exchangedFor(library: Footprint, options: FootprintExchange, copperLayers: Int, random: Random = Random.Default): Footprint {
    val turned = if (library.isOnBack == isOnBack) library else library.flipped(library.at, TurnOver(Flip.TOP_BOTTOM, copperLayers))
    return Exchanger(this, turned, options, random).run()
}

private class Exchanger(
    private val old: Footprint,
    private val new: Footprint,
    private val options: FootprintExchange,
    private val random: Random,
) {
    private val alignment = (if (options.alignsPads) old.alignment(new) else null) ?: Alignment(Angle.ZERO, Point.ZERO)

    /** The ids that things of the library get on the board. */
    private val ids = hashMapOf(new.id to old.id)

    fun run(): Footprint {
        match(old.points, new.points) { a, b -> likeness(a.at == b.at, a.size == b.size, a.layer == b.layer) }
        match(old.zones, new.zones) { a, b ->
            if ((a.rule == null) !=
                (b.rule == null)
            ) {
                0
            } else {
                likeness(a.layers == b.layers, a.outline == b.outline, a.priority == b.priority)
            }
        }
        match(old.groups, new.groups) { a, b -> likeness(a.name == b.name, a.members.size == b.members.size) }
        return new.copy(
            transform = transform(),
            fields = fields(),
            pads = pads(),
            drawings = drawings(),
            height = old.height,
            origin = old.origin,
            componentClasses = old.componentClasses,
            overrides = if (options.takesOverrides) new.overrides else old.overrides,
            attributes = attributes(),
            variants = old.variants,
            embedded = embedded(),
            models = if (options.takesModels) new.models else old.models,
            isPlaced = old.isPlaced,
            isLocked = old.isLocked,
        ).renewed { ids.getOrPut(it) { Uuid.random(random) } }
    }

    private fun transform() = old.transform.copy(
        offset = old.transform.apply(alignment.shift),
        rotation = (old.transform.rotation + alignment.turn).normalized(),
        scaleX = if (options.takesScale) new.transform.scaleX else old.transform.scaleX,
        scaleY = if (options.takesScale) new.transform.scaleY else old.transform.scaleY,
    )

    private fun attributes(): Set<Footprint.Attribute> {
        if (options.takesAttributes) return if (options.takesOverrides) new.attributes else new.attributes.withBridgesOf(old)
        return if (options.takesOverrides) old.attributes.withBridgesOf(new) else old.attributes
    }

    private fun Set<Footprint.Attribute>.withBridgesOf(other: Footprint): Set<Footprint.Attribute> {
        val bridges = Footprint.Attribute.ALLOWS_MASK_BRIDGES
        return if (bridges in other) this + bridges else this - bridges
    }

    private fun embedded() = if (options.takesModels) {
        new.embedded
    } else {
        new.embedded.copy(files = new.embedded.files + old.embedded.files.filterValues { it.kind == EmbeddedFile.Kind.MODEL })
    }

    private fun pads(): List<Pad> = match(old.pads, new.pads) { a, b ->
        if (a.number != b.number) 0 else likeness(a.at == b.at, a.kind == b.kind, a.stack == b.stack)
    }.map { (pad, before) ->
        val named = pad.copy(
            net = if (before == null || pad.layers.copper.isEmpty()) Nets.NONE else before.net,
            pinName = before?.pinName.orEmpty(),
            pinType = before?.pinType.orEmpty(),
        )
        if (before == null || options.takesOverrides) named else named.withOverridesOf(before)
    }

    private fun Pad.withOverridesOf(other: Pad): Pad = copy(
        clearance = other.clearance,
        maskMargin = other.maskMargin,
        pasteMargin = other.pasteMargin,
        pasteMarginRatio = other.pasteMarginRatio,
        stack = stack.withJoinsOf(other.stack),
    )

    private fun PadStack.withJoinsOf(other: PadStack): PadStack = copy(
        shapes = shapes.mapValues { (layer, shape) ->
            val its = other.shape(layer)
            shape.copy(
                zoneJoin = its.zoneJoin,
                thermalGap = its.thermalGap,
                spokeWidth = its.spokeWidth,
                ownSpokeAngle = its.ownSpokeAngle,
            )
        },
    )

    private fun fields(): List<FootprintField> {
        val kept = HashSet<String>()
        val fields = new.fields.map { field ->
            val before = old.field(field.name) ?: return@map field
            kept += field.name
            ids[field.text.id] = before.text.id
            val takesText = when (field.name) {
                FootprintField.REFERENCE -> false
                // A value that only repeats the name of the footprint is not one of the part.
                FootprintField.VALUE -> old.value == old.source.name
                else -> options.takesTexts && !options.keepsFields
            }
            FootprintField(
                field.name,
                restyled(field.text, before.text, takesText),
                isVisible = if (options.takesTextLayers) field.isVisible else before.isVisible,
            )
        }
        return if (options.dropsExtraTexts && !options.keepsFields) fields else fields + old.fields.filter { it.name !in kept }
    }

    private fun drawings(): List<BoardDrawing> {
        val kept = HashSet<Uuid>()
        val drawings = match(old.drawings, new.drawings, ::likeness).map { (drawing, before) ->
            if (drawing !is BoardText || before !is BoardText) return@map drawing
            kept += before.id
            restyled(drawing, before, options.takesTexts)
        }
        return if (options.dropsExtraTexts) drawings else drawings + old.drawings.filter { it is BoardText && it.id !in kept }
    }

    private fun restyled(text: BoardText, before: BoardText, takesText: Boolean): BoardText {
        val angle = if (options.takesTextPlaces) text.content.format.angle else before.content.format.angle
        val style = if (options.takesTextStyles) text.content.format else before.content.format
        return text.copy(
            content = text.content.copy(
                text = if (takesText) text.content.text else before.content.text,
                format = style.copy(angle = angle),
            ),
            at = if (options.takesTextPlaces) text.at else (before.at - alignment.shift).rotated(-alignment.turn),
            layer = if (options.takesTextLayers) text.layer else before.layer,
            isKnockout = if (options.takesTextStyles) text.isKnockout else before.isKnockout,
            drawn = null,
            isLocked = before.isLocked,
        )
    }

    /**
     * The items of [new] in their order, each with the one of [old] whose place and id it takes: one that is the same if there is one,
     * and else the most alike of those left. What is not [alike] at all gets an id of its own.
     */
    private fun <T : BoardItem> match(old: List<T>, new: List<T>, alike: (T, T) -> Int): List<Pair<T, T?>> {
        val left = LinkedHashSet(old.indices.toList())
        val matches = IntArray(new.size) { -1 }
        fun pair(i: Int, j: Int) {
            left -= i
            matches[j] = i
            ids[new[j].id] = old[i].id
        }
        val same = old.indices.groupByTo(HashMap()) { old[it].renewed { NO_ID } }
        for (j in new.indices) same[new[j].renewed { NO_ID }]?.removeFirstOrNull()?.let { pair(it, j) }
        val pairs = ArrayList<Triple<Int, Int, Int>>()
        for (j in new.indices.filter { matches[it] < 0 }) left.mapTo(pairs) { i -> Triple(alike(old[i], new[j]), i, j) }
        for ((_, i, j) in pairs.filter { it.first > 0 }.sortedWith(compareBy({ -it.first }, { it.second }, { it.third }))) {
            if (i in left && matches[j] < 0) pair(i, j)
        }
        return new.indices.map { new[it] to old.getOrNull(matches[it]) }
    }

    private companion object {
        val NO_ID = Uuid(0, 0)
    }
}

/** 1 for two things of one kind, and more the more they agree in. */
private fun likeness(vararg agrees: Boolean): Int = 1 + agrees.count { it }

private fun likeness(a: BoardDrawing, b: BoardDrawing): Int = when (a) {
    is BoardText if b is BoardText -> likeness(
        a.content.text == b.content.text,
        a.at == b.at,
        a.layer == b.layer,
        a.content.format == b.content.format,
    )
    is BoardShape if b is BoardShape && a.figure::class == b.figure::class -> likeness(a.layer == b.layer, a.figure == b.figure)
    else -> if (a::class == b::class) likeness(a.layers == b.layers) else 0
}
