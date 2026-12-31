package dittotrace.board.rules

import dittotrace.board.HoleMouth
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.SideFinish
import dittotrace.board.Track
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.board.view.PadItem
import dittotrace.maths.rounded
import dittotrace.model.Layer

/** How the properties of holes are called for a kind of item: its two sides, and the measures of a bore and of a sink. */
private class HoleWords(val front: String, val back: String, val bore: String, val sink: String)

private fun <T> PropertySection<T>.addHoleFinish(words: HoleWords, stack: (T) -> PadStack, hasRoundHole: (PadStack) -> Boolean) {
    fun roundStack(item: T) = stack(item).takeIf(hasRoundHole)
    addMouth(words.front, words) { item -> roundStack(item)?.front }
    addMouth(words.back, words) { item -> roundStack(item)?.back }
    addBackdrills(stack)
}

/** What a hole is like on one [side]: [finish] gives that, and null for items without a round hole. */
private fun <T> PropertySection<T>.addMouth(side: String, words: HoleWords, finish: (T) -> SideFinish?) {
    say("$side Post-machining") { item ->
        finish(item)?.let { of(it.mouth?.run { if (isCone) "Countersink" else "Counterbore" } ?: "Not post-machined") } ?: RuleValue.Missing
    }
    fun measure(name: String, isOf: (HoleMouth) -> Boolean, value: (HoleMouth) -> RuleValue) =
        say("$side $name") { finish(it)?.mouth?.takeIf(isOf)?.let(value) ?: RuleValue.Missing }
    measure("Post-machining Size", { true }) { of(it.size) }
    measure(words.bore, { !it.isCone }) { of(it.depth) }
    measure(words.sink, { it.isCone }) { of(it.tenthDegrees / TENTHS) }
}

private fun PadStack.backdrill(side: Layer) = listOfNotNull(secondDrill, thirdDrill).find { it.size.x > 0 && it.first == side }

private fun <T> PropertySection<T>.addBackdrills(stack: (T) -> PadStack) {
    say("Backdrill Mode") {
        val isOnFront = stack(it).backdrill(Layer.FRONT_COPPER) != null
        val isOnBack = stack(it).backdrill(Layer.BACK_COPPER) != null
        of(
            when {
                isOnFront && isOnBack -> "Backdrill both"
                isOnFront -> "Backdrill top"
                isOnBack -> "Backdrill bottom"
                else -> "No backdrill"
            },
        )
    }
    for ((name, side) in listOf("Top" to Layer.FRONT_COPPER, "Bottom" to Layer.BACK_COPPER)) {
        say("$name Backdrill Size") { stack(it).backdrill(side)?.let { drill -> of(drill.size.x) } ?: RuleValue.Missing }
        ask("$name Backdrill Must-Cut") { item, facts ->
            stack(item).backdrill(side)?.let { drill -> of(facts.layerName(drill.last)) } ?: RuleValue.Missing
        }
    }
}

private const val TENTHS = 10.0

internal fun PropertyList.addPads() {
    section(ItemKind.PAD, cast = { (it as PadItem).placed }) {
        place("Position X") { of(it.at.x) }
        place("Position Y") { of(it.at.y) }
        say("Orientation") { of(it.angle.degrees) }
        say("Size X") { given(it.pad.stack.mode == PadStack.Mode.SAME) { of(it.size(Layer.FRONT_COPPER).x) } }
        say("Size Y") {
            given(it.pad.stack.mode == PadStack.Mode.SAME && it.pad.stack.main.kind != PadShape.Kind.CIRCLE) {
                of(it.size(Layer.FRONT_COPPER).y)
            }
        }
        say("Corner Radius Size") {
            given(it.pad.stack.hasRoundCorners) {
                of(it.size(Layer.FRONT_COPPER).let { size -> (minOf(size.x, size.y) * it.pad.stack.main.cornerRatio).rounded() })
            }
        }
    }
    section(ItemKind.PAD, cast = { it.item as Pad }) {
        addPadKinds()
        say("Pad Number") { given(it.kind != Pad.Kind.HOLE) { of(it.number) } }
        say("Pin Name") { of(it.pinName) }
        say("Pin Type") { RuleValue.PinType(it.pinType) }
        say("Corner Radius Ratio") { given(it.stack.hasRoundCorners) { of(it.stack.main.cornerRatio) } }
        say("Hole Size X") { of(it.stack.drill?.size?.x ?: 0) }
        say("Hole Size Y") { given(!it.stack.hasRoundHole) { of(it.stack.drill?.size?.y ?: 0) } }
        addHoleFinish(HoleWords("Top", "Bottom", "Counterbore Depth", "Countersink Angle"), { it.stack }, { it.hasRoundHole })
        say("Pad To Die Length") { given(it.kind != Pad.Kind.HOLE) { of(it.lengthInPart) } }
        say("Pad To Die Delay") { given(it.kind != Pad.Kind.HOLE) { of(it.delayInPart) } }
        say("Clearance Override") { of(it.clearance) }
        say("Soldermask Margin Override") { of(it.maskMargin) }
        say("Solderpaste Margin Override") { of(it.pasteMargin) }
        say("Solderpaste Margin Ratio Override") { of(it.pasteMarginRatio) }
        say("Zone Connection Style") { join(it.stack.main.zoneJoin) }
        say("Thermal Relief Spoke Width") { of(it.stack.main.spokeWidth) }
        say("Thermal Relief Spoke Angle") { of(it.stack.main.spokeAngle.degrees) }
        say("Thermal Relief Gap") { of(it.stack.main.thermalGap) }
    }
}

/** A hole is round where nothing says it is a slot, also that of a pad without any. */
private val PadStack.hasRoundHole: Boolean get() = drill?.isSlot != true

private val PadStack.hasRoundCorners: Boolean get() = mode == PadStack.Mode.SAME &&
    (main.kind == PadShape.Kind.ROUNDED_RECTANGLE || main.kind == PadShape.Kind.CHAMFERED_RECTANGLE)

private fun PropertySection<Pad>.addPadKinds() {
    say("Pad Type") {
        of(
            when (it.kind) {
                Pad.Kind.PLATED_HOLE -> "Through-hole"
                Pad.Kind.SURFACE -> "SMD"
                Pad.Kind.EDGE_CONNECTOR -> "Edge connector"
                Pad.Kind.HOLE -> "NPTH, mechanical"
                Pad.Kind.NOT_PART -> "Non-component"
            },
        )
    }
    say("Pad Shape") { given(it.stack.mode == PadStack.Mode.SAME) { of(label(it.stack.main.kind)) } }
    say("Hole Shape") { of(if (it.stack.hasRoundHole) "Round" else "Oblong") }
    say("Simulation Electrical Type") {
        of(
            when (it.terminal) {
                null -> "None"
                Pad.Terminal.SOURCE -> "Source"
                Pad.Terminal.SINK -> "Sink"
            },
        )
    }
    say("Fabrication Property") { of(it.role?.let(::label) ?: "None") }
    say("Copper Layers") {
        of(
            when (it.stack.unusedRings) {
                UnusedRings.KEEP -> "All copper layers"
                UnusedRings.REMOVE -> "Connected layers only"
                UnusedRings.KEEP_ENDS -> "Front, back and connected layers"
                UnusedRings.ONLY_ENDS -> "Start and end layers only"
            },
        )
    }
}

private fun label(role: Pad.Role): String = when (role) {
    Pad.Role.BGA -> "BGA pad"
    Pad.Role.GLOBAL_FIDUCIAL -> "Fiducial, global to board"
    Pad.Role.LOCAL_FIDUCIAL -> "Fiducial, local to footprint"
    Pad.Role.TEST_POINT -> "Test point pad"
    Pad.Role.HEAT_SINK -> "Heatsink pad"
    Pad.Role.CASTELLATED -> "Castellated pad"
    Pad.Role.MECHANICAL -> "Mechanical pad"
    Pad.Role.PRESS_FIT -> "Press-fit pad"
}

private fun label(kind: PadShape.Kind): String = when (kind) {
    PadShape.Kind.CIRCLE -> "Circle"
    PadShape.Kind.RECTANGLE -> "Rectangle"
    PadShape.Kind.OVAL -> "Oval"
    PadShape.Kind.TRAPEZOID -> "Trapezoid"
    PadShape.Kind.ROUNDED_RECTANGLE -> "Rounded rectangle"
    PadShape.Kind.CHAMFERED_RECTANGLE -> "Chamfered rectangle"
    PadShape.Kind.CUSTOM -> "Custom"
}

internal fun PropertyList.addTracks() = section(ItemKind.TRACK, cast = { it.item as Track }) {
    place("Position X") { of(it.start.x) }
    place("Position Y") { of(it.start.y) }
    place("Start X") { of(it.start.x) }
    place("Start Y") { of(it.start.y) }
    place("End X") { of(it.end.x) }
    place("End Y") { of(it.end.y) }
    say("Width") { of(it.width) }
    say("Soldermask") { given(it.layer.isOuterCopper) { of(it.hasMaskOpening) } }
    say("Soldermask Margin Override") { given(it.layer.isOuterCopper) { of(it.maskMargin) } }
}

internal fun PropertyList.addVias() = section(ItemKind.VIA, cast = { it.item as Via }) {
    place("Position X") { of(it.at.x) }
    place("Position Y") { of(it.at.y) }
    say("Automatically Update Net") { of(!it.isFree) }
    say("Diameter") { of(it.width()) }
    say("Hole") { of(it.drill) }
    ask("Layer Top") { via, facts -> facts.layer(via.first) }
    ask("Layer Bottom") { via, facts -> facts.layer(via.last) }
    say("Via Type") {
        of(
            when (it.kind) {
                Via.Kind.THROUGH -> "Through"
                Via.Kind.BLIND -> "Blind"
                Via.Kind.BURIED -> "Buried"
                Via.Kind.MICRO -> "Micro"
            },
        )
    }
    fun finish(name: String, word: String, value: (PadStack) -> Boolean?) = say(name) {
        of(
            when (value(it.stack)) {
                null -> "From board stackup"
                true -> word
                false -> "Not ${word.lowercase()}"
            },
        )
    }
    finish("Front Tenting", "Tented") { it.front.hasMask }
    finish("Back Tenting", "Tented") { it.back.hasMask }
    finish("Front Covering", "Covered") { it.front.isCovered }
    finish("Back Covering", "Covered") { it.back.isCovered }
    finish("Front Plugging", "Plugged") { it.front.isPlugged }
    finish("Back Plugging", "Plugged") { it.back.isPlugged }
    finish("Capping", "Capped") { it.isCapped }
    finish("Filling", "Filled") { it.isFilled }
    addHoleFinish(HoleWords("Front", "Back", "Post-machining Depth", "Post-machining Angle"), { it.stack }, { true })
}
