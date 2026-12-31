package dittotrace.solver

/**
 * Some [relations] of a system with the numbers they share. Each unknown stands for one number, or for several that are the same:
 * [slots] has the unknown of each number, -1 where it does not change.
 */
internal class Part(val relations: List<Relation>, private val slots: IntArray, val unknowns: Int, values: DoubleArray) {
    val values = values.copyOf()
    private val slopes = DoubleArray(relations.maxOfOrNull { it.numbers.size } ?: 0)
    private val owned: Array<IntArray> = run {
        val lists = Array(unknowns) { ArrayList<Int>(1) }
        for (number in slots.indices) if (slots[number] >= 0) lists[slots[number]].add(number)
        Array(unknowns) { lists[it].toIntArray() }
    }

    fun position(): DoubleArray = DoubleArray(unknowns) { values[owned[it][0]] }

    fun moveTo(position: DoubleArray) {
        for (unknown in 0 until unknowns) for (number in owned[unknown]) values[number] = position[unknown]
    }

    fun errors(): DoubleArray = DoubleArray(relations.size) { relations[it].run { weight * error(values) } }

    /** Half the sum of the squared errors. */
    fun error(): Double = errors().let { it.dot(it) } / 2

    /** How each error grows with each unknown. */
    fun slopes(): Matrix {
        val matrix = Matrix(relations.size, unknowns)
        relations.forEachIndexed { row, relation -> addSlopes(relation) { unknown, slope -> matrix[row, unknown] += slope } }
        return matrix
    }

    private inline fun addSlopes(relation: Relation, add: (Int, Double) -> Unit) {
        relation.slopes(values, slopes)
        relation.numbers.forEachIndexed { i, number -> if (slots[number] >= 0) add(slots[number], relation.weight * slopes[i]) }
    }

    /** How [error] grows with each unknown. */
    fun gradient(): DoubleArray {
        val gradient = DoubleArray(unknowns)
        for (relation in relations) {
            val error = relation.weight * relation.error(values)
            addSlopes(relation) { unknown, slope -> gradient[unknown] += error * slope }
        }
        return gradient
    }

    /** How much of [step] can be done at once. */
    fun longestStep(step: DoubleArray): Double {
        val byNumber = DoubleArray(slots.size) { if (slots[it] >= 0) step[slots[it]] else 0.0 }
        return relations.fold(LONGEST) { limit, relation -> relation.longestStep(values, byNumber, limit) }
    }

    private companion object {
        const val LONGEST = 1e10
    }
}
