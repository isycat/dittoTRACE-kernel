package dittotrace.netlist.files

import dittotrace.model.compareNatural
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.NetlistUse
import dittotrace.netlist.PinOnNet
import dittotrace.netlist.pinsByNumber
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.TextOwner

/**
 * What Allegro reads: the [netlist], and for each device the text of a file of its name in the directory `devices` beside it.
 * [warnings] tell of references that Allegro does not take.
 */
data class AllegroNetlist(val netlist: String, val devices: Map<String, String>, val warnings: List<String>)

fun NetlistSource.toAllegro(origin: NetlistOrigin): AllegroNetlist = AllegroWriter(this).write(origin)

private class AllegroWriter(private val source: NetlistSource) {
    /** Parts that are the same device: the same kind of reference, value and footprint. */
    private class Device(val name: String, val value: String, val tolerance: String, val parts: List<PlacedSymbol>)

    private val symbols = source.symbols
    private val parts = source.parts(NetlistUse.BOARD).map { it.symbol }.filter { symbols.drawn(it)?.pins?.isNotEmpty() == true }
    private val files = LinkedHashMap<String, String>()

    fun write(origin: NetlistOrigin): AllegroNetlist {
        val text = buildString {
            append("(NETLIST)\n(Source: ${origin.file})\n(Date: ${origin.time})\n\$PACKAGES\n")
            val devices = parts.groupBy {
                Triple(prefix(source.reference(it)), stored(it, FieldKind.VALUE), stored(it, FieldKind.FOOTPRINT))
            }
                .values.map(::device)
            devices.distinctBy { it.name }.sortedBy { it.name }.forEach { append(packageLine(it)) }
            append("\$A_PROPERTIES\n")
            for ((room, on) in parts.groupBy { room(it.place, origin) }.entries.sortedBy { it.key }) {
                if (room.isNotEmpty()) append("'ROOM' '$room' ; ${listed(on.map(source::reference).sortedWith(::compareNatural))}\n")
            }
            append("\$NETS\n")
            source.netPins(NetlistUse.BOARD).sortedBy { it.name }.forEach { net ->
                val pins = net.pins.filter { !it.reference.isOfNoPart }.ifEmpty { return@forEach }.sortedWith(ALLEGRO_ORDER)
                val nodes = pins.flatMap { on -> source.padsOf(on.symbol, on.pin.number).map { "${on.reference}.$it" } }
                append("${quoted(net.name).uppercase()}; ${listed(nodes)}\n")
            }
            append("\$END\n")
        }
        return AllegroNetlist(text, files, parts.flatMap(::warnings))
    }

    private fun warnings(part: PlacedSymbol): List<String> {
        val reference = source.reference(part)
        return listOfNotNull(
            "Reference $reference is longer than the $LONGEST_NAME characters Allegro accepts by default."
                .takeIf { reference.length > LONGEST_NAME },
            "Reference $reference contains a character Allegro rejects ($REFUSED).".takeIf { reference.any { it in REFUSED } },
        )
    }

    private fun listed(items: List<String>) = items.joinToString(",\n\t")

    private fun prefix(reference: String) = reference.takeWhile { it !in '0'..'9' }

    /** The text of a field as it is stored, with its variables in it. */
    private fun stored(it: PlacedSymbol, kind: FieldKind) = it.symbol.field(kind)?.let { field -> symbols.text(it, field) }.orEmpty()

    private fun packageLine(device: Device): String {
        val value = if (device.value.length > 1 &&
            device.value.startsWith("'")
        ) {
            device.value.substring(1, device.value.length - 1)
        } else {
            device.value
        }
        val head = when {
            value.isEmpty() && device.tolerance.isEmpty() -> "! '${device.name}'"
            device.tolerance.isEmpty() -> "! '${device.name}' ! '$value'"
            else -> "! '${device.name}' ! '$value' ! ${device.tolerance}"
        }
        return "$head ; ${listed(device.parts.map(source::reference))}\n"
    }

    private fun device(parts: List<PlacedSymbol>): Device {
        val first = parts.first()
        val footprint = stored(first, FieldKind.FOOTPRINT)
        val name = deviceName("${stored(first, FieldKind.VALUE)}_$footprint".trimEnd('_'))
        val device = Device(name, field(parts, "Spice_Model", "VALUE"), field(parts, "TOLERANCE", "TOL"), inOrder(parts))
        files[name] = deviceFile(device, parts, footprint.substringAfterLast(':'))
        return device
    }

    private fun inOrder(parts: List<PlacedSymbol>) = parts.sortedWith { a, b ->
        val (one, other) = source.reference(a) to source.reference(b)
        if (one == other) source.texts.pathName(a.place).compareTo(source.texts.pathName(b.place)) else compareNatural(one, other)
    }

    private fun deviceFile(device: Device, parts: List<PlacedSymbol>, footprint: String): String = buildString {
        val library = checkNotNull(symbols.drawn(parts.first()))
        val others = library.footprintFilters.filter { '*' !in it && '?' !in it }.map { it.substringAfterLast(':') }
        val body = footprint.ifEmpty { others.firstOrNull() ?: device.name }
        append("PACKAGE '${deviceName(body)}'\nCLASS IC\n")
        val pins = library.pinsByNumber()
        append("PINCOUNT ${pins.size}\n")
        if (pins.isNotEmpty()) {
            append("PINORDER MAIN ").append(pins.joinToString("") { ",\n\t${pinName(it)}" })
            append("\nFUNCTION MAIN MAIN ").append(pins.joinToString("") { ",\n\t${it.number}" }).append('\n')
        }
        fun property(name: String, text: String) {
            if (text.isNotEmpty()) append("PACKAGEPROP $name $text\n")
        }
        property("VALUE", device.value)
        property("TOL", device.tolerance)
        val alternates = if (footprint.isEmpty()) others.drop(1) else others
        if (alternates.isNotEmpty()) property("ALT_SYMBOLS", "'(${alternates.joinToString(",")})'")
        property("PART_NUMBER", field(parts, "PART_NUMBER", "mpn", "mfr_pn"))
        property("HEIGHT", field(parts, "HEIGHT"))
        append("END\n")
    }

    /** What the first of the [parts] says that has text in one of the fields, or else what their libraries say. */
    private fun field(parts: List<PlacedSymbol>, vararg names: String): String {
        fun List<Field>.asked() = names.asSequence().mapNotNull { name -> find { it.name.equals(name, ignoreCase = true) } }
        val placed = parts.asSequence().flatMap { part ->
            part.symbol.fields.asked().map { source.texts.shown(TextOwner.OfSymbol(part), it) }
        }
        val ofLibrary = parts.asSequence().flatMap { part ->
            val library = checkNotNull(symbols.drawn(part))
            library.fields.asked().map { source.texts.shownOn(library, it.text, part.place) }
        }
        return quoted((placed + ofLibrary).firstOrNull { it.isNotEmpty() }.orEmpty())
    }

    /** The sheet as the name of a room: that of the file for the one at the top, and dashes between the others. */
    private fun room(place: SheetPlace, origin: NetlistOrigin): String {
        val path = source.texts.pathName(place).trim('/').ifEmpty { origin.file.substringAfterLast('/').substringBeforeLast('.') }
        return path.map {
            if (it == '/') {
                '-'
            } else if (isPlain(it) || it in "_-") {
                it
            } else {
                '_'
            }
        }.joinToString("")
    }

    private companion object {
        const val LONGEST_NAME = 31
        const val REFUSED = "()'!@"

        val ALLEGRO_ORDER = Comparator<PinOnNet> { a, b ->
            val numbers = a.pin.number.toULongOrNull() to b.pin.number.toULongOrNull()
            val (first, second) = numbers
            when {
                a.reference != b.reference -> compareNatural(a.reference, b.reference)
                first != null && second != null -> first.compareTo(second)
                else -> a.pin.number.compareTo(b.pin.number)
            }
        }

        fun isPlain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        fun deviceName(text: String) = text.lowercase().map { if (isPlain(it) || it in "_-") it else '_' }.joinToString("")

        fun pinName(pin: LibraryPin) = "${pin.name}__${pin.number}".ascii { isPlain(it) || it in "_+?/-" }

        /** [text] in the characters Allegro reads, in quotes where it needs them. */
        fun quoted(text: String): String {
            val plain = text.replace('\u00B5', 'u').replace('\u03BC', 'u').ascii { it in ' '..'~' && it !in "!'" }
            return if (plain.all { isPlain(it) || it in "_/" }) plain else "'$plain'"
        }

        /** The text with a question mark for each byte that is not one that [isKept] takes. */
        inline fun String.ascii(isKept: (Char) -> Boolean): String = buildString {
            for (byte in encodeToByteArray()) byte.toInt().toChar().let { append(if (byte >= 0 && isKept(it)) it else '?') }
        }
    }
}
