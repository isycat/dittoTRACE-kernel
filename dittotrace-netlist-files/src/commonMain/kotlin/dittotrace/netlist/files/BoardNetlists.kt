package dittotrace.netlist.files

import dittotrace.netlist.NetPins
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.partsById
import dittotrace.netlist.text
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol

internal fun String.withoutSpaces() = replace(' ', '_')

/** Whether the reference is of a symbol that is no part. */
internal val String.isOfNoPart: Boolean get() = startsWith("#")

/** The nets with the pins of parts on them as `reference` to `number`. */
private fun NetPins.ofParts(): List<Pair<String, String>> = pins.filter { !it.reference.isOfNoPart }.map { it.reference to it.pin.number }

/** The netlist that Cadstar reads. */
fun NetlistSource.toCadstar(origin: NetlistOrigin): String = buildString {
    append(".HEA\n.TIM ${origin.time}\n.APP \"${origin.program}\"\n.TYP FULL\n\n")
    for (part in partsById(NetlistUse.BOARD)) {
        val value = text(part, FieldKind.VALUE).withoutSpaces()
        val footprint = text(part, FieldKind.FOOTPRINT).ifEmpty { "\$noname" }
        append(".ADD_COM     ${reference(part)}     \"$value\"     \"$footprint\"\n")
    }
    append('\n')
    for ((name, net) in netPins(NetlistUse.BOARD).map { "\"${it.name}\"" to it }.sortedBy { it.first }) {
        val pins = net.ofParts()
        if (pins.size < 2) continue
        pins.forEachIndexed { i, (reference, number) ->
            when (i) {
                0 -> append("\n.ADD_TER   $reference   $number     $name\n")
                1 -> append(".TER       $reference   $number\n")
                else -> append("            $reference   $number\n")
            }
        }
    }
    append("\n.END\n")
}

private const val ORCAD_NUMBER_WIDTH = 4

/** The netlist that OrCAD PCB II reads. */
fun NetlistSource.toOrcad(origin: NetlistOrigin): String = buildString {
    append("( { EESchema Netlist Version 1.1 created  ${origin.time} }\n")
    for (part in partsById(NetlistUse.BOARD)) {
        val footprint = text(part, FieldKind.FOOTPRINT).withoutSpaces().ifEmpty { "\$noname" }
        val path = (part.place.path.steps.drop(1) + part.symbol.id).joinToString("") { "/$it" }
        append(" ( $path $footprint  ${reference(part)} ${text(part, FieldKind.VALUE).withoutSpaces()}\n")
        for (pad in pads(part, NetlistUse.BOARD)) {
            append("  ( ${pad.number.padStart(ORCAD_NUMBER_WIDTH)} ${pad.net.withoutSpaces()} )\n")
        }
        append(" )\n")
    }
    append(")\n*\n")
}

private const val PADS_REFERENCE_WIDTH = 16
private const val PADS_PINS_ON_LINE = 6

/** The netlist that PADS reads. */
fun NetlistSource.toPads(): String = buildString {
    fun packageOf(part: PlacedSymbol) =
        text(part, FieldKind.FOOTPRINT).trim().ifEmpty { text(part, FieldKind.VALUE).trim() }.withoutSpaces()
    append("*PADS-PCB*\n*PART*\n")
    for (part in partsById(NetlistUse.BOARD)) append("${reference(part).padEnd(PADS_REFERENCE_WIDTH)} ${packageOf(part)}\n")
    append("\n*NET*\n")
    for (net in netPins(NetlistUse.BOARD).sortedBy { it.name }) {
        val pins = net.ofParts()
        if (pins.size < 2) continue
        append("*SIGNAL* ${net.name}\n")
        pins.forEachIndexed { i, (reference, number) ->
            append("$reference.$number").append(if (i != 0 && i % PADS_PINS_ON_LINE == 0) '\n' else ' ')
        }
        append('\n')
    }
    append("*END*\n")
}
