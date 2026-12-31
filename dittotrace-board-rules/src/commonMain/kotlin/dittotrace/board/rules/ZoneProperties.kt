package dittotrace.board.rules

import dittotrace.board.Pad
import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.board.ZoneStyle
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.drawing.Fill
import dittotrace.geometry.Point

internal fun PropertyList.addZones() = section(ItemKind.ZONE, cast = { it.item as Zone }) {
    fun corner(name: String, value: (Point) -> Int) =
        place(name) { it.outline?.outline?.takeIf { line -> line.size > 0 }?.let { line -> of(value(line[0])) } ?: of(0) }
    corner("Position X") { it.x }
    corner("Position Y") { it.y }
    say("Priority") { given(it.isCopperFill) { of(it.priority) } }
    say("Name") { of(it.name) }
    addRuleArea()
    addFill()
    addHatch()
    addThieving()
    addJoins()
}

private fun PropertySection<Zone>.style(name: String, value: (ZoneStyle) -> RuleValue) =
    say(name) { given(it.isCopperFill && !it.isThieving) { value(it.style) } }

private fun PropertySection<Zone>.addRuleArea() {
    fun rule(name: String, value: (RuleArea) -> RuleValue) = say(name) { it.rule?.let(value) ?: RuleValue.Missing }
    rule("Keep Out Tracks") { of(it.forbidsTracks) }
    rule("Keep Out Vias") { of(it.forbidsVias) }
    rule("Keep Out Pads") { of(it.forbidsPads) }
    rule("Keep Out Zone Fills") { of(it.forbidsFills) }
    rule("Keep Out Footprints") { of(it.forbidsFootprints) }
    rule("Enable") { of(it.placesFootprints) }
    rule("Source Type") {
        of(
            when (it.source) {
                is RuleArea.PlacementSource.Sheet -> "Sheet Name"
                is RuleArea.PlacementSource.ComponentClass -> "Component Class"
                is RuleArea.PlacementSource.OfGroup -> "Group"
            },
        )
    }
    rule("Source Name") { of(it.source.name) }
}

private fun PropertySection<Zone>.addFill() {
    say("Fill Mode") {
        given(it.isCopperFill) {
            of(
                when (it.style.mode) {
                    ZoneStyle.Mode.SOLID -> "Solid fill"
                    ZoneStyle.Mode.HATCH -> "Hatch pattern"
                    ZoneStyle.Mode.THIEVING -> "Copper thieving"
                },
            )
        }
    }
    say("Clearance") { given(it.isCopperFill) { of(it.style.clearance) } }
    say("Minimum Width") { given(it.isCopperFill) { of(it.style.minWidth) } }
}

private fun PropertySection<Zone>.addHatch() {
    fun hatch(name: String, value: (ZoneStyle.Hatch) -> RuleValue) = style(name) { value(it.hatch) }
    hatch("Hatch Orientation") { of(it.angle.degrees) }
    hatch("Hatch Width") { of(it.width) }
    hatch("Hatch Gap") { of(it.gap) }
    hatch("Hatch Minimum Hole Ratio") { of(it.minHoleRatio) }
    hatch("Smoothing Effort") { of(it.smoothing) }
    hatch("Smoothing Amount") { of(it.smoothingValue) }
}

private fun PropertySection<Zone>.addThieving() {
    fun thieving(name: String, value: (ZoneStyle.Thieving) -> RuleValue) = say(name) { given(it.isThieving) { value(it.style.thieving) } }
    thieving("Thieving Pattern") {
        of(
            when (it.pattern) {
                ZoneStyle.Thieving.Pattern.DOTS -> "Dots"
                ZoneStyle.Thieving.Pattern.SQUARES -> "Squares"
                ZoneStyle.Thieving.Pattern.HATCH -> "Hatch"
            },
        )
    }
    thieving("Thieving Element Size") { of(it.size) }
    thieving("Thieving Gap") { of(it.gap) }
    thieving("Thieving Line Width") { of(it.lineWidth) }
    thieving("Thieving Stagger") { of(it.isStaggered) }
    thieving("Thieving Orientation") { of(it.angle.degrees) }
}

private fun PropertySection<Zone>.addJoins() {
    style("Remove Islands") {
        of(
            when (it.islands) {
                ZoneStyle.Islands.REMOVE -> "Always"
                ZoneStyle.Islands.KEEP -> "Never"
                ZoneStyle.Islands.REMOVE_SMALL -> "Below area limit"
            },
        )
    }
    style("Minimum Island Area") { of(it.minIslandArea.toDouble()) }
    style("Pad Connections") { join(it.padJoin) }
    style("Thermal Relief Gap") { of(it.thermalGap) }
    style("Thermal Relief Spoke Width") { of(it.spokeWidth) }
}
