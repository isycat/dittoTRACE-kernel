package dittotrace.solver

import kotlin.math.sqrt

/** What is known of a system: how many ways its numbers can still go, and the tags of relations that say too much. */
data class Diagnosis(
    val freedom: Int,
    /** Relations that cannot all hold. */
    val conflicting: Set<Int> = emptySet(),
    /** Relations that follow from others. */
    val redundant: Set<Int> = emptySet(),
)

/**
 * Numbers and the relations between them. Each relation has a tag, which several may share. Those of tag [WISH] are to hold as well as
 * the others let them, by their weights; all others must hold.
 */
class RelationSystem {
    internal var values = DoubleArray(16)
    internal val relations = ArrayList<Relation>()
    private var isUnknown = BooleanArray(16)

    /** What the relations that must hold were found to be, until one of them changes. */
    private var known: Known? = null

    private class Known(val diagnosis: Diagnosis, val spare: Set<Relation>)

    /** How many numbers there are. */
    var size = 0
        private set

    operator fun get(number: Int): Double = values[number]

    operator fun set(number: Int, value: Double) {
        values[number] = value
    }

    /** Adds a number, which stays as it is unless it is made unknown by [free]. */
    fun add(value: Double): Int {
        if (size == values.size) {
            values = values.copyOf(2 * size)
            isUnknown = isUnknown.copyOf(2 * size)
        }
        values[size] = value
        isUnknown[size] = false
        return size++
    }

    /** Lets a solution change just the [numbers]. */
    fun free(numbers: Iterable<Int>) {
        isUnknown.fill(false)
        for (number in numbers) isUnknown[number] = true
        known = null
    }

    fun isFree(number: Int): Boolean = isUnknown[number]

    fun add(relation: Relation, tag: Int, weight: Double = 1.0) {
        relation.tag = tag
        relation.weight = weight
        relation.prepare(values)
        relations += relation
        if (tag != WISH) known = null
    }

    /** Forgets the numbers from the one at [size] on, which no relation may name any more. */
    fun shrink(size: Int) {
        this.size = size
    }

    fun remove(tag: Int) {
        val isChanged = relations.removeAll { it.tag == tag }
        if (isChanged && tag != WISH) known = null
    }

    /** Changes the unknown numbers so that the relations hold, or come as near to it as was found. */
    fun solve(): Outcome {
        val spare = (known ?: examined()).spare
        val used = relations.filter { it !in spare }
        val outcome = clusters(used).maxOfOrNull { solve(it) } ?: Outcome.SOLVED
        if (outcome != Outcome.SOLVED) return outcome
        return if (spare.all { it.weightedError(values).let { error -> error * error <= SMALL } }) Outcome.SOLVED else Outcome.STILL
    }

    private fun Relation.weightedError(values: DoubleArray) = weight * error(values)

    private fun solve(cluster: Cluster): Outcome {
        val (soft, hard) = cluster.relations.partition { it.tag == WISH }
        val parts = listOf(hard, soft).filter { it.isNotEmpty() }.map { Part(it, cluster.slots, cluster.unknowns, values) }
        if (parts.isEmpty() || cluster.unknowns == 0) return Outcome.SOLVED
        val outcome = if (parts.size == 2) solve(parts[0], parts[1]) else parts[0].solve()
        for (number in 0 until size) if (cluster.slots[number] >= 0) values[number] = parts[0].values[number]
        return outcome
    }

    private class Cluster(val relations: List<Relation>, val slots: IntArray, val unknowns: Int)

    /** The [used] relations in groups that share no unknowns. Numbers that must be the same become one unknown. */
    private fun clusters(used: List<Relation>): List<Cluster> {
        val linked = Links(size)
        val same = Links(size)
        val rest = ArrayList<Relation>()
        for (relation in used) {
            val free = relation.numbers.filter { isUnknown[it] }
            for (number in free) linked.join(free[0], number)
            if (relation is Same && relation.tag != WISH && free.size == 2) {
                // The first number is the one whose value both take.
                same.join(relation.first, relation.second)
            } else if (free.isNotEmpty()) {
                rest += relation
            }
        }
        val slots = HashMap<Int, IntArray>()
        val counts = HashMap<Int, Int>()
        for (number in 0 until size) {
            if (!isUnknown[number]) continue
            val cluster = linked.root(number)
            val own = slots.getOrPut(cluster) { IntArray(size) { -1 } }
            val kept = same.root(number)
            if (own[kept] < 0) own[kept] = counts.getOrElse(cluster) { 0 }.also { counts[cluster] = it + 1 }
            own[number] = own[kept]
            values[number] = values[kept]
        }
        return rest.groupBy { relation -> linked.root(relation.numbers.first { isUnknown[it] }) }
            .map { (cluster, group) -> Cluster(group, slots.getValue(cluster), counts.getValue(cluster)) }
    }

    /** Sets of numbers that belong together. */
    private class Links(size: Int) {
        private val parents = IntArray(size) { it }

        fun root(number: Int): Int {
            var at = number
            while (parents[at] != at) {
                parents[at] = parents[parents[at]]
                at = parents[at]
            }
            return at
        }

        fun join(first: Int, second: Int) {
            parents[root(second)] = root(first)
        }
    }

    /** What the relations that must hold leave open and which of them say too much, by how they work where the numbers are now. */
    fun diagnose(): Diagnosis = examined().diagnosis

    private fun examined(): Known = examine().also { known = it }

    /** Relations that share no unknowns say nothing about each other, so each group is looked at by itself. */
    private fun examine(): Known {
        val linked = Links(size)
        val hard = relations.filter { it.tag != WISH }
        for (relation in hard) relation.numbers.filter { isUnknown[it] }.let { free -> for (number in free) linked.join(free[0], number) }
        val unknowns = (0 until size).filter { isUnknown[it] }.groupBy(linked::root)
        val groups = hard.groupBy { relation -> relation.numbers.firstOrNull { isUnknown[it] }?.let(linked::root) }
        val found = groups.map { (root, group) -> examine(group, unknowns[root].orEmpty()) }
        val diagnosis = Diagnosis(
            freedom = found.sumOf { it.diagnosis.freedom } + unknowns.filterKeys { it !in groups }.values.sumOf { it.size },
            conflicting = found.flatMapTo(HashSet()) { it.diagnosis.conflicting },
            redundant = found.flatMapTo(HashSet()) { it.diagnosis.redundant },
        )
        return Known(diagnosis, found.flatMapTo(HashSet()) { it.spare })
    }

    private fun examine(hard: List<Relation>, numbers: List<Int>): Known {
        val unknowns = numbers.size
        if (unknowns == 0) return Known(Diagnosis(0), emptySet())
        val slots = IntArray(size) { -1 }
        numbers.forEachIndexed { slot, number -> slots[number] = slot }
        val part = Part(hard, slots, unknowns, values)
        val parts = QrParts(part.slopes().transposed().withoutGaps())
        val rank = parts.rank(INDEPENDENT)
        if (hard.size == rank) return Known(Diagnosis(unknowns - rank), emptySet())
        val groups = parts.dependentColumns(rank).map { group -> group.map { hard[it] } }
        val skipped = skipped(groups, hard)
        val without = Part(hard.filter { it !in skipped }, slots, unknowns, values)
        // Where the rest can hold, a skipped relation that then holds too was one too many.
        val spare = if (without.solve() == Outcome.SOLVED) {
            skipped.filterTo(HashSet()) { it.weightedError(without.values).let { error -> error * error < SMALL } }
        } else {
            emptySet()
        }
        val (redundantGroups, conflicts) = groups.partition { group -> group.any { it in spare } }
        val independent = hard.size - redundantGroups.size
        val diagnosis = Diagnosis(
            freedom = unknowns - if (unknowns == rank) maxOf(rank, independent) else rank,
            conflicting = conflicts.flatMapTo(HashSet()) { group -> group.map { it.tag } } - STRUCTURE,
            redundant = spare.mapTo(HashSet()) { it.tag } - hard.filter { it !in spare }.mapTo(HashSet()) { it.tag },
        )
        return Known(diagnosis, spare)
    }

    /** Chooses relations to leave out so that none of the [groups] says too much, those first that are in the most groups. */
    private fun skipped(groups: List<List<Relation>>, hard: List<Relation>): Set<Relation> {
        val sizes = hard.groupingBy { it.tag }.eachCount()
        val skipped = HashSet<Relation>()
        val open = groups.indices.toMutableSet()
        while (true) {
            val places = LinkedHashMap<Relation, MutableList<Int>>()
            for (i in open) {
                for (relation in groups[i]) if (relation.tag != STRUCTURE) places.getOrPut(relation, ::ArrayList).add(i)
            }
            val most = places.entries.maxWithOrNull(
                compareBy({ it.value.size }, { -sizes.getValue(it.key.tag) }, { it.key.tag }),
            ) ?: return skipped
            for ((relation, at) in places) {
                if (relation.tag != most.key.tag) continue
                skipped += relation
                open -= at.toSet()
            }
        }
    }

    companion object {
        /** The tag of relations that are to hold as well as the others let them. */
        const val WISH = -1

        /** The tag of relations that are never left out, as those that make up a shape. */
        const val STRUCTURE = 0

        /** Relations are independent where a pivot is more than this part of the largest. */
        private const val INDEPENDENT = 1e-13
        private const val SMALL = 1e-10
    }
}

/** What has shrunk to nothing runs in no direction, and says nothing about where it could go. */
private fun Matrix.withoutGaps(): Matrix = apply { for (i in data.indices) if (!data[i].isFinite()) data[i] = 0.0 }

fun RelationSystem.addPoint(x: Double, y: Double) = PointAt(add(x), add(y))

fun RelationSystem.snapshot(): DoubleArray = values.copyOf(size)

/** Sets the first numbers to those of [snapshot]. */
fun RelationSystem.restore(snapshot: DoubleArray) {
    snapshot.copyInto(values)
}

/** How far off the relations of [tag] are on the whole, null where there are none. */
fun RelationSystem.error(tag: Int): Double? {
    val errors = relations.filter { it.tag == tag }.map { it.weight * it.error(values) }
    return if (errors.isEmpty()) null else sqrt(errors.sumOf { it * it } / errors.size)
}

fun RelationSystem.isFinite(): Boolean = (0 until size).all { values[it].isFinite() }
