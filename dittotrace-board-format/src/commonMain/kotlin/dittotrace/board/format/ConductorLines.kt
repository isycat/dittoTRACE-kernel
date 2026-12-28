package dittotrace.board.format

import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.SideFinish
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.drawing.format.Words
import dittotrace.drawing.format.YES_NO
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LineSlot
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** `front 0.25 1,2 3,4`: pieces of track, end to end. */
internal object TrackForm : Words(isRun = true) {
    val layer = first("layer", ValueKind.LAYER)
    val width = first("width", ValueKind.LENGTH)
    val hasMaskOpening = word("bare")
    val maskMargin = word("mask-margin", ValueKind.LENGTH)
    val isLocked = word("locked")
    val id = word("id", ValueKind.ID)
}

/** `via 1,2 0.6 hole 0.3`. */
internal object ViaForm : Words("via") {
    val at = first("x,y", ValueKind.PLACE)
    val size = first("size", ValueKind.LENGTH)
    val hole = word("hole", ValueKind.LENGTH)
    val kind = Via.Kind.entries.associateWith { word(it.name.lowercase(), ValueKind.LAYER and ValueKind.LAYER) }
    val rings = word("unused-rings", ValueKind.choice(UnusedRings.entries))
    val masks = word("masked", SIDES)
    val covers = word("covered", SIDES)
    val plugs = word("plugged", SIDES)
    val isFilled = word("filled", YES_NO)
    val isCapped = word("capped", YES_NO)
    val second = word("back-drill", DRILL)
    val third = word("front-drill", DRILL)
    val frontMouth = word("front-mouth", MOUTH)
    val backMouth = word("back-mouth", MOUTH)
    val isFree = word("free")
    val teardrops = TeardropWords(this)
    val isLocked = word("locked")
    val id = word("id", ValueKind.ID)
}

private val DRILL: ValueKind<Pair<Pair<Int, Layer>, Layer>> get() = ValueKind.LENGTH and ValueKind.LAYER and ValueKind.LAYER

/** Its form, its size, its depth and its angle in degrees, where 0 is not known. */
private val MOUTH: ValueKind<Pair<Pair<Pair<Boolean, Int>, Int>, Double>>
    get() = ValueKind.choice(mapOf("cone" to true, "step" to false)) and ValueKind.LENGTH and ValueKind.LENGTH and ValueKind.NUMBER

private const val TENTHS = 10.0

/** Says what [via] is, but for its notes and its own sizes on some layers. */
internal fun LineValues.set(via: Via, id: Uuid?) {
    val form = ViaForm
    val stack = via.stack
    clear()
    this[form.at] = via.at
    this[form.size] = stack.main.size.x
    this[form.hole] = stack.drill?.size?.x
    val isPlain = via.kind == Via.Kind.THROUGH && via.first == Layer.FRONT_COPPER && via.last == Layer.BACK_COPPER
    if (!isPlain) this[form.kind.getValue(via.kind)] = via.first to via.last
    say(form.rings, stack.unusedRings, UnusedRings.KEEP)
    say(form.masks, stack.front.hasMask to stack.back.hasMask, NOTHING)
    say(form.covers, stack.front.isCovered to stack.back.isCovered, NOTHING)
    say(form.plugs, stack.front.isPlugged to stack.back.isPlugged, NOTHING)
    this[form.isFilled] = stack.isFilled
    this[form.isCapped] = stack.isCapped
    set(form.second, stack.secondDrill)
    set(form.third, stack.thirdDrill)
    set(form.frontMouth, stack.front.mouth)
    set(form.backMouth, stack.back.mouth)
    say(form.isFree, via.isFree)
    form.teardrops.set(this, via.teardrops)
    say(form.isLocked, via.isLocked)
    this[form.id] = id
}

private val NOTHING: Pair<Boolean?, Boolean?> = null to null

private fun LineValues.set(slot: LineSlot<Pair<Pair<Int, Layer>, Layer>>, drill: Drill?) {
    this[slot] = drill?.let { it.size.x to it.first to it.last }
}

private fun LineValues.set(slot: LineSlot<Pair<Pair<Pair<Boolean, Int>, Int>, Double>>, mouth: HoleMouth?) {
    this[slot] = mouth?.let { it.isCone to it.size to it.depth to it.tenthDegrees / TENTHS }
}

private fun LineValues.drill(slot: LineSlot<Pair<Pair<Int, Layer>, Layer>>): Drill? =
    this[slot]?.let { (start, last) -> Drill(Point(start.first, start.first), false, start.second, last) }

private fun LineValues.mouth(slot: LineSlot<Pair<Pair<Pair<Boolean, Int>, Int>, Double>>): HoleMouth? =
    this[slot]?.let { (start, angle) -> HoleMouth(start.first.first, start.first.second, start.second, (angle * TENTHS + HALF).toInt()) }

private const val HALF = 0.5

/** The copper and the holes of the via that these values are of, with its [sizes] on layers where it has its own. */
internal class ViaStacks {
    private val shapes = HashMap<Int, PadShape>()

    private fun shape(size: Int) = shapes.getOrPut(size) { PadShape(size = Point(size, size)) }

    fun of(values: LineValues, first: Layer, last: Layer, sizes: Map<Layer, Int>, mode: PadStack.Mode): PadStack {
        val form = ViaForm
        val all = HashMap<Layer, PadShape>(sizes.size + 1)
        for ((layer, size) in sizes) all[layer] = shape(size)
        all[Layer.FRONT_COPPER] = shape(values[form.size] ?: 0)
        val (frontMask, backMask) = values[form.masks] ?: NOTHING
        val (frontCover, backCover) = values[form.covers] ?: NOTHING
        val (frontPlug, backPlug) = values[form.plugs] ?: NOTHING
        return PadStack(
            all,
            mode,
            values[form.hole]?.let { Drill(Point(it, it), false, first, last) },
            values.drill(form.second),
            values.drill(form.third),
            side(values.mouth(form.frontMouth), frontMask, frontCover, frontPlug),
            side(values.mouth(form.backMouth), backMask, backCover, backPlug),
            values[form.isFilled],
            values[form.isCapped],
            values[form.rings] ?: UnusedRings.KEEP,
        )
    }

    private fun side(mouth: HoleMouth?, hasMask: Boolean?, isCovered: Boolean?, isPlugged: Boolean?): SideFinish =
        SideFinish(mouth, hasMask, isCovered, isPlugged).let { if (it == SideFinish.DEFAULT) SideFinish.DEFAULT else it }
}
