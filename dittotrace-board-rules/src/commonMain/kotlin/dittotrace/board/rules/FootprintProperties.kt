package dittotrace.board.rules

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintVariant
import dittotrace.board.Zone
import dittotrace.board.rules.RuleValue.Companion.of
import dittotrace.geometry.normalized

internal fun PropertyList.addFootprints() = section(ItemKind.FOOTPRINT, cast = { it.item as Footprint }) {
    place("Position X") { of(it.at.x) }
    place("Position Y") { of(it.at.y) }
    say("Orientation") { of(it.transform.rotation.normalized().degrees) }
    say("Scale X") { of(it.transform.scaleX) }
    say("Scale Y") { of(it.transform.scaleY) }
    say("Reference") { of(it.reference) }
    for (name in listOf(FootprintField.VALUE, FootprintField.DATASHEET, FootprintField.DESCRIPTION)) {
        ask(name) { footprint, facts ->
            (footprint.variants[facts.variant]?.fields?.get(name) ?: footprint.field(name)?.value)?.let(::of) ?: RuleValue.Missing
        }
    }
    say("Library Link") { of(it.source.toString()) }
    say("Library Description") { of(it.description) }
    say("Keywords") { of(it.keywords) }
    say("Height") { of(it.height) }
    ask("Component Class") { footprint, facts -> of(facts.componentClasses(footprint).joinToString(",")) }
    ask("ComponentClass") { footprint, facts ->
        facts.componentClasses(footprint).let { names -> RuleValue.Classes(names, names.joinToString(",")) }
    }
    say("Footprint Type") {
        of(
            when (it.mounting) {
                Footprint.Mounting.THROUGH_HOLE -> "Through hole"
                Footprint.Mounting.SURFACE -> "SMD"
                null -> "Unspecified"
            },
        )
    }
    fun flag(name: String, attribute: Footprint.Attribute, ofVariant: (FootprintVariant) -> Boolean?) = ask(name) { footprint, facts ->
        of(footprint.variants[facts.variant]?.let(ofVariant) ?: (attribute in footprint))
    }
    say("Not in Schematic") { of(Footprint.Attribute.BOARD_ONLY in it) }
    flag("Exclude From Position Files", Footprint.Attribute.NOT_IN_POSITION_FILES) { it.isNotInPositionFiles }
    flag("Exclude From Bill of Materials", Footprint.Attribute.NOT_IN_BOM) { it.isNotInBom }
    flag("Exclude From Simulation", Footprint.Attribute.NOT_IN_SIMULATION) { it.isNotInSimulation }
    flag("Do not Populate", Footprint.Attribute.NOT_FITTED) { it.isNotFitted }
    say("Exempt From Courtyard Requirement") { of(Footprint.Attribute.WITHOUT_COURTYARD in it) }
    say("Clearance Override") { of(it.overrides.clearance) }
    say("Solderpaste Margin Override") { of(it.overrides.pasteMargin) }
    say("Solderpaste Margin Ratio Override") { of(it.overrides.pasteMarginRatio) }
    say("Zone Connection Style") { join(it.overrides.zoneJoin) }
}
