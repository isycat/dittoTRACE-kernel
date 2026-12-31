package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.Netlist
import dittotrace.netlist.NetlistPart

/**
 * Finds the footprints of parts whose symbols are on another sheet than the [footprints] know, as after they were cut there and
 * pasted elsewhere. A symbol keeps its id then, and only the way to it is another.
 */
internal class MovedParts(footprints: Iterable<Footprint>, design: Design) {
    private val known = footprints.mapTo(HashSet()) { it.origin.path }

    /** The footprints that lead to no symbol, by the id of the one they had. */
    private val lost: Map<Uuid, List<Footprint>> = footprints
        .filter { it.origin.path.steps.isNotEmpty() && Footprint.Attribute.BOARD_ONLY !in it && design.part(it.origin.path) == null }
        .groupBy { it.origin.path.steps.last() }

    /** Those that no part was found for so far, also where they never led to one. */
    private val without: List<Footprint> = footprints.filter {
        Footprint.Attribute.BOARD_ONLY !in it && (it.origin.path.steps.isEmpty() || design.part(it.origin.path) == null)
    }

    /** How many parts lack a footprint, by the ids of their symbols. */
    private val lacking: Map<Uuid, Int> = if (lost.isEmpty()) {
        emptyMap()
    } else {
        design.parts.filter { !isKnown(it) }.flatMap { it.ids }.groupingBy { it }.eachCount()
    }

    /** Whether a footprint leads to [part] where it is. */
    private fun isKnown(part: DesignPart) = part.paths.any { it in known }

    /** The footprints for [part] where none leads to it: those of the same name, or the only one that there is for its symbol. */
    fun footprintsOf(part: DesignPart): List<Footprint> {
        if (without.isEmpty() || isKnown(part)) return emptyList()
        val candidates = part.ids.flatMap { lost[it].orEmpty() }
        val named = candidates.filter { it.reference.equals(part.reference, ignoreCase = true) }
        val isOnly = candidates.size == 1 && part.ids.all { (lacking[it] ?: 0) <= 1 }
        return named.ifEmpty { if (isOnly) candidates else listOfNotNull(alike[part]) }
    }

    /** What a part is known by when its symbol is another: all of it has to be the same. */
    private data class Likeness(val reference: String, val value: String, val footprint: String)

    private val DesignPart.likeness get() = Likeness(reference.uppercase(), value(null), footprint.name)
    private val Footprint.likeness get() = Likeness(reference.uppercase(), value, source.name)

    /** The footprints that are like one part in all, and no other is, where both have no other half. */
    private val alike: Map<DesignPart, Footprint> = if (without.isEmpty()) {
        emptyMap()
    } else {
        val parts = design.parts.filter { !isKnown(it) && !it.part.attributes.isExcludedFromBoard }
            .filter { part -> part.ids.none { it in lost } }.groupBy { it.likeness }
        without.groupBy { it.likeness }.mapNotNull { (likeness, footprints) ->
            val part = parts[likeness]?.singleOrNull() ?: return@mapNotNull null
            footprints.singleOrNull()?.takeIf { isSameFootprint(it.source, part.footprint) }?.let { part to it }
        }.toMap()
    }

    /** The footprints that no part is for in any way. */
    val unlinked: List<Footprint> = design.parts.flatMapTo(HashSet()) { part -> footprintsOf(part).map { it.id } }
        .let { found -> without.filter { it.id !in found } }

    private val DesignPart.ids: List<Uuid> get() = part.otherIds + part.id
}

/** The parts of [netlist] that belong on this board and have no footprint there. */
fun Board.lacking(netlist: Netlist): List<NetlistPart> {
    val design = Design(netlist)
    val footprints = all<Footprint>().toList()
    val known: Set<UuidPath> = footprints.mapTo(HashSet()) { it.origin.path }
    val moved = MovedParts(footprints, design)
    return design.parts.filter { !it.part.attributes.isExcludedFromBoard }
        .filter { it.paths.none(known::contains) && moved.footprintsOf(it).isEmpty() }
        .map { it.part }
}
