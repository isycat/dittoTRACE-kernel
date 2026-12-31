package dittotrace.step

/** A product of a STEP file that is not part of another one there, by the numbers of its definition and of its shape. */
internal class PartRoot(val definition: Int, val shape: Int) {
    companion object {
        /** The roots of [file], of which there is at least one. */
        fun of(file: StepFile): List<PartRoot> {
            val children = file.all("NEXT_ASSEMBLY_USAGE_OCCURRENCE").mapNotNullTo(HashSet()) { reference(file.values(it), CHILD) }
            val shapes = LinkedHashMap<Int, Int>()
            for (id in file.all("SHAPE_DEFINITION_REPRESENTATION")) {
                val (described, shape) = file.values(id).map(::reference)
                if (described == null || shape == null || !file.isA(described, "PRODUCT_DEFINITION_SHAPE")) continue
                val definition = reference(file.values(described), DESCRIBED) ?: continue
                if (DEFINITIONS.any { file.isA(definition, it) }) shapes.getOrPut(definition) { shape }
            }
            // The other way to make a part of others: its shape shows theirs.
            val shown = file.all("REPRESENTATION_MAP").mapNotNullTo(HashSet()) { reference(file.values(it), 1) }
            val free = shapes.filter { it.key !in children }
            val roots = free.filter { it.value !in shown }.ifEmpty { free }.map { (definition, shape) -> PartRoot(definition, shape) }
            return roots.ifEmpty { throw StepError("The STEP file has no part in it") }
        }

        private const val CHILD = 4
        private const val DESCRIBED = 2
        private val DEFINITIONS = listOf("PRODUCT_DEFINITION", "PRODUCT_DEFINITION_WITH_ASSOCIATED_DOCUMENTS")
    }
}

private fun reference(value: String): Int? = if (value.startsWith('#')) value.drop(1).toIntOrNull() else null

private fun reference(values: List<String>, index: Int): Int? = values.getOrNull(index)?.let(::reference)

/** The product that the one with this [definition] is a version of. */
internal fun StepFile.productOf(definition: Int): Int? = reference(values(definition), 2)?.let { reference(values(it), 2) }

/** The text of the [shape] with an [item] more. */
internal fun StepFile.shapeWith(shape: Int, item: Int): String {
    val text = text(shape)
    val (name, items) = values(shape)
    val more = items.dropLast(1) + (if (items == "()") "" else ",") + "#$item)"
    return text.replaceFirst("$name,$items", "$name,$more")
}

/** The text of a [product] with another [name]. */
internal fun StepFile.renamed(product: Int, name: String): String =
    "PRODUCT(" + (listOf(quoted(name), quoted(name)) + values(product).drop(2)).joinToString(",") + ")"

/** The same shapes [scale] times as large: their numbers stay, but the unit that they are in is another one. */
internal fun StepFile.scaled(scale: Double): StepFile {
    val texts = HashMap<Int, String>()
    var next = lastId
    val exponents = ++next
    texts[exponents] = "DIMENSIONAL_EXPONENTS(1.,0.,0.,0.,0.,0.,0.)"
    val units = mixed { "GLOBAL_UNIT_ASSIGNED_CONTEXT" in it }
        .flatMap { UNITS.find(it)?.groupValues?.get(1).orEmpty().split(',') }.mapNotNull(::reference).distinct()
    for (unit in units) {
        if ("LENGTH_UNIT" !in text(unit)) continue
        val (base, factor) = resolved(unit)
        val plain = ++next
        val measure = ++next
        texts[plain] = base
        texts[measure] = "LENGTH_MEASURE_WITH_UNIT(LENGTH_MEASURE(${number(factor * scale)}),#$plain)"
        texts[unit] = "(CONVERSION_BASED_UNIT('SCALED',#$measure)LENGTH_UNIT()NAMED_UNIT(#$exponents))"
    }
    return with(texts)
}

/** The unit of the system of units that [unit] is made of, and how many of those it is. */
private fun StepFile.resolved(unit: Int): Pair<String, Double> {
    val text = text(unit)
    val measure = CONVERSION.find(text)?.groupValues?.get(1)?.toInt() ?: return text to 1.0
    val (factor, base) = MEASURE.find(text(measure))?.destructured ?: throw StepError("A unit of length is not understood")
    val (plain, more) = resolved(base.toInt())
    return plain to factor.toDouble() * more
}

private val UNITS = Regex("""GLOBAL_UNIT_ASSIGNED_CONTEXT\(\(([^)]*)\)""")
private val CONVERSION = Regex("""CONVERSION_BASED_UNIT\('[^']*',#(\d+)\)""")
private val MEASURE = Regex("""MEASURE\(([-+.\dEe]+)\).*#(\d+)""")
