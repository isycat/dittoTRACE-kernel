package dittotrace.schematic.editing

import dittotrace.schematic.PlacedSymbols

/**
 * The reference suffix that a copy of a sheet with [suffix] gets where the ones [inUse] are taken, and others that the caller
 * knows to be [taken]: `_M1` counts on to `_M2`, and `_A` to `_B`. What has nothing to count on stays as it is.
 */
fun nextSuffix(suffix: String, inUse: Set<String>, taken: (String) -> Boolean = { false }): String {
    fun isFree(candidate: String) = candidate !in inUse && !taken(candidate)
    if (suffix.isEmpty() || isFree(suffix)) return suffix
    val stem = suffix.trimEnd { it in '0'..'9' }
    if (stem.length < suffix.length) {
        val highest = inUse.filter { it.trimEnd { c -> c in '0'..'9' } == stem }
            .mapNotNull { it.substring(stem.length).toULongOrNull() }.maxOrNull() ?: 0uL
        return generateSequence(highest + 1uL) { it + 1uL }
            .map { stem + it.toString().padStart(suffix.length - stem.length, '0') }.first(::isFree)
    }
    for (letters in listOf('A'..'Z', 'a'..'z')) {
        val start = suffix.trimEnd { it in letters }
        if (suffix.length - start.length !in 1..LETTERS_THAT_COUNT) continue
        val highest = inUse.filter { it.trimEnd { c -> c in letters } == start && it.length - start.length <= LETTERS_THAT_COUNT }
            .maxOfOrNull { PlacedSymbols.unitNumber(it.substring(start.length), letters.first) } ?: 0
        return generateSequence(highest + 1) { it + 1 }.map { start + PlacedSymbols.unitName(it, letters.first) }.first(::isFree)
    }
    return suffix
}

/** Longer runs of letters are words. */
private const val LETTERS_THAT_COUNT = 2
