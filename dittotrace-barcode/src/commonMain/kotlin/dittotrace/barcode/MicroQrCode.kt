package dittotrace.barcode

/** A square code of up to 17 modules a side, for short texts of ISO 8859-1. There is none of [Redundancy.HIGH]. */
fun microQrCode(text: String, redundancy: Redundancy): Code {
    if (text.isEmpty()) return Code.Refused(Code.Reason.EMPTY)
    val bytes = text.latinBytes() ?: return Code.Refused(Code.Reason.WRONG_CHARACTER)
    if (bytes.size > LONGEST) return Code.Refused(Code.Reason.TOO_LONG)
    val needed = when {
        bytes.all { it.isDigit } -> QrMode.DIGITS
        bytes.all { signValue(it) >= 0 } -> QrMode.SIGNS
        else -> QrMode.BYTES
    }
    for (kind in MICRO_KINDS) {
        val room = kind.rooms[redundancy] ?: continue
        if (needed in kind.heads.unusable) continue
        val written = QrText(bytes, kind.heads)
        if (written.size <= room.dataBits) return drawn(kind, room, written)
    }
    return Code.Refused(Code.Reason.TOO_LONG)
}

private const val LONGEST = 35

/** The room for data and checks of one kind of code with one redundancy, and the [number] of the two together. */
private class MicroRoom(val number: Int, val dataBits: Int, val checkBytes: Int)

private class MicroKind(val size: Int, val endBits: Int, val heads: QrHeads, val rooms: Map<Redundancy, MicroRoom>)

/** The four kinds, from the smallest. */
private val MICRO_KINDS: List<MicroKind> = listOf(
    MicroKind(
        size = 11,
        endBits = 3,
        QrHeads(intArrayOf(0, 0, 0), 0, intArrayOf(3, 0, 0), setOf(QrMode.SIGNS, QrMode.BYTES)),
        mapOf(Redundancy.LOW to MicroRoom(0, 20, 2)),
    ),
    MicroKind(
        size = 13,
        endBits = 5,
        QrHeads(intArrayOf(0, 1, 0), 1, intArrayOf(4, 3, 0), setOf(QrMode.BYTES)),
        mapOf(Redundancy.LOW to MicroRoom(1, 40, 5), Redundancy.MEDIUM to MicroRoom(2, 32, 6)),
    ),
    MicroKind(
        size = 15,
        endBits = 7,
        QrHeads(intArrayOf(0, 1, 2), 2, intArrayOf(5, 4, 4)),
        mapOf(Redundancy.LOW to MicroRoom(3, 84, 6), Redundancy.MEDIUM to MicroRoom(4, 68, 8)),
    ),
    MicroKind(
        size = 17,
        endBits = 9,
        QrHeads(intArrayOf(0, 1, 2), 3, intArrayOf(6, 5, 5)),
        mapOf(
            Redundancy.LOW to MicroRoom(5, 128, 8),
            Redundancy.MEDIUM to MicroRoom(6, 112, 10),
            Redundancy.QUARTER to MicroRoom(7, 80, 14),
        ),
    ),
)

private fun drawn(kind: MicroKind, room: MicroRoom, text: QrText): Modules {
    val bits = Bits()
    text.writeTo(bits)
    bits.add(0, minOf(kind.endBits, room.dataBits - bits.size))
    bits.add(0, minOf((BYTE - bits.size % BYTE) % BYTE, room.dataBits - bits.size))
    repeat((room.dataBits - bits.size) / BYTE) { bits.add(fillByte(it), BYTE) }
    bits.add(0, room.dataBits - bits.size)
    // Codes of an odd number have half a byte at the end of the data.
    val data = bits.bytes((room.dataBits + BYTE - 1) / BYTE)
    ReedSolomon(QR_POLYNOMIAL, room.checkBytes, 0).checkBytes(data).forEach { bits.add(it, BYTE) }

    val size = kind.size
    val grid = QrGrid(size)
    grid.drawTiming(0)
    grid.drawFinder(FINDER_CENTER, FINDER_CENTER)
    drawFormat(grid, 0)
    grid.fill(bits.size, skipped = -1, top = 1) { bits[it] }
    val best = MASKS.indices.maxBy { index ->
        grid.turnOver(QR_MASKS[MASKS[index]])
        edgeScore(grid).also { grid.turnOver(QR_MASKS[MASKS[index]]) }
    }
    grid.turnOver(QR_MASKS[MASKS[best]])
    drawFormat(grid, withCheckBits(room.number shl 2 or best, FORMAT_GENERATOR, FORMAT_CHECK_BITS) xor FORMAT_MASK)
    return grid.modules()
}

/** Counts the dark modules on the two sides without timing lines, as those are what tells the code from its surroundings. */
private fun edgeScore(grid: QrGrid): Int {
    val end = grid.size - 1
    val right = (1..end).count { grid.dark[it * grid.size + end] }
    val bottom = (1..end).count { grid.dark[end * grid.size + it] }
    return minOf(right, bottom) * WEIGHT_OF_LIGHTER_SIDE + maxOf(right, bottom)
}

private fun drawFormat(grid: QrGrid, format: Int) {
    for (i in 0 until BYTE) grid.take(FORMAT_LINE, i + 1, format shr i and 1 != 0)
    for (i in 1 until BYTE) grid.take(BYTE - i, FORMAT_LINE, format shr i + BYTE - 1 and 1 != 0)
}

/** Which of the masks of the large codes these have. */
private val MASKS = intArrayOf(1, 4, 6, 7)
private const val FORMAT_MASK = 0x4445
private const val WEIGHT_OF_LIGHTER_SIDE = 16
