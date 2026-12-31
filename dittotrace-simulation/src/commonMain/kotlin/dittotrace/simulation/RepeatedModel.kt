package dittotrace.simulation

/** How a part of several units is simulated: as one device, or as one copy of its model for each unit. */
class Decomposition(val isRepeated: Boolean, val sharedPins: List<String> = emptyList()) {
    /** The text of the field `Sim.Decomposition`; empty for one device. */
    override fun toString(): String = when {
        !isRepeated -> ""
        sharedPins.isEmpty() -> "mode=repeat"
        else -> "mode=repeat shared=${sharedPins.joinToString(",")}"
    }

    companion object {
        /** Reads the field `Sim.Decomposition`. Whatever does not ask for copies is one device. */
        fun parse(text: String): Decomposition {
            val words = text.split(' ', '\t', '\r', '\n')
            if (words.none { it.startsWith(MODE) && it.endsWith("=repeat", ignoreCase = true) }) return Decomposition(false)
            return Decomposition(
                true,
                words.filter {
                    it.startsWith(SHARED)
                }.flatMap { it.removePrefix(SHARED).split(',') }.filter { it.isNotEmpty() },
            )
        }

        private const val MODE = "mode="
        private const val SHARED = "shared="
    }
}

/** The pins of one unit of a part: each pin of the symbol with the pin of the model it goes to. */
class UnitPins(val unit: Int, val pins: List<Pair<String, String>>) {
    companion object {
        /**
         * Reads the field `Sim.Pins` of one [unit] of the symbol [reference]. Text that joins no two pins, or one pin twice,
         * gives a line of [problems] and null.
         */
        fun parse(text: String, unit: Int, reference: String, problems: MutableList<String>): UnitPins? {
            val pins = LinkedHashMap<String, String>()
            for (word in text.split(' ', '\t', '\r', '\n').filter { it.isNotEmpty() }) {
                val split = word.indexOf('=')
                if (split <= 0 || split == word.length - 1) {
                    problems += "Symbol '$reference' has a malformed Sim.Pins entry '$word'."
                    return null
                }
                val number = word.substring(0, split)
                val pin = word.substring(split + 1)
                val known = pins.getOrPut(number) { pin }
                if (known != pin) {
                    problems += "Symbol '$reference' maps pin '$number' to both '$known' and '$pin'."
                    return null
                }
            }
            return UnitPins(unit, pins.toList())
        }
    }
}

/**
 * A subcircuit that holds one copy of a library's model for each unit of a part. Its [name] comes from what is in it, so
 * parts that are alike share one definition.
 */
class RepeatedModel private constructor(private val baseName: String, private val copies: List<List<String>>, pins: List<ModelPin>) :
    Model(ModelType.SUBCKT, ModelShape.REPEATED, ParameterTable.EMPTY) {
    init {
        pins.forEach(::addPin)
    }

    val name: String =
        buildString {
            append(baseName).append('|')
            for (pin in pins) append(pin.name).append(',')
            append('|')
            for (nodes in copies) {
                for (node in nodes) append(node).append(',')
                append(';')
            }
        }.let { "kicad_mu_${identifier(baseName)}_${copies.size}u_${hash(it).toHexString()}" }

    internal fun definition(): String = buildString {
        append(".subckt $name")
        for (pin in pins) append(" ${pin.name}")
        append('\n')
        copies.forEachIndexed { i, nodes -> append("X${i + 1} ${nodes.joinToString(" ")} $baseName\n") }
        append(".ends\n")
    }

    companion object {
        /**
         * One copy of the model [base], which the library calls [baseName], for each of the [units] that has a pin of its own.
         * The [shared] pins are joined between the copies. Units that do not fit the model give a line of [problems] and null.
         */
        fun of(base: Model, baseName: String, units: List<UnitPins>, shared: List<String>, problems: MutableList<String>): RepeatedModel? {
            try {
                return create(base, baseName, units, shared)
            } catch (e: ModelProblem) {
                problems += e.message.orEmpty()
                return null
            }
        }

        private fun refuse(problem: String): Nothing = throw ModelProblem(problem)

        private fun create(base: Model, baseName: String, units: List<UnitPins>, sharedPins: List<String>): RepeatedModel {
            if (base.parameters.all.any { it.isOnItem }) {
                refuse("Repeat-per-unit decomposition does not support model '$baseName' because it has subcircuit parameters.")
            }
            val names = base.pins.map { it.name }
            sharedPins.firstOrNull { it !in names }?.let { refuse("Shared pin '$it' is not a pin of model '$baseName'.") }
            val shared = sharedPins.toSet()
            val numbers = units.map { numbersByPin(it, names, baseName) }
            val sharedNumbers = shared.associateWith { sharedNumber(it, numbers) }
            names.firstOrNull { it !in shared && numbers.none { unit -> it in unit } }?.let {
                refuse("Model '$baseName' pin '$it' is neither shared nor assigned to any unit.")
            }
            val copied = numbers.filter { unit -> unit.keys.any { it !in shared } }
            if (copied.isEmpty()) refuse("Repeat-per-unit decomposition produced no instances.")
            val copies =
                copied.mapIndexed { i, unit ->
                    names.map { pin -> (sharedNumbers[pin] ?: unit[pin])?.let(::node) ?: "nc_${i}_${identifier(pin)}" }
                }
            val outer =
                copied.flatMap { unit -> names.filter { it !in shared }.mapNotNull { unit[it] } } +
                    names.mapNotNull { sharedNumbers[it] }
            return RepeatedModel(baseName, copies, outer.distinct().map { ModelPin(node(it), it) })
        }

        /** For each pin of the model that the unit has, the number of the symbol's pin. */
        private fun numbersByPin(unit: UnitPins, names: List<String>, baseName: String): Map<String, String> {
            val numbers = LinkedHashMap<String, String>()
            for ((number, pin) in unit.pins) {
                if (pin !in names) refuse("Unit ${unit.unit} maps to unknown pin '$pin' of model '$baseName'.")
                val known = numbers.getOrPut(pin) { number }
                if (known != number) {
                    refuse("Unit ${unit.unit} maps model pin '$pin' to both symbol pins '$known' and '$number'.")
                }
            }
            return numbers
        }

        private fun sharedNumber(pin: String, units: List<Map<String, String>>): String {
            val numbers = units.mapNotNull { it[pin] }.distinct()
            if (numbers.isEmpty()) refuse("Shared pin '$pin' is not connected on any unit.")
            return numbers.singleOrNull() ?: refuse("Shared pin '$pin' resolves to more than one net.")
        }

        /** The net inside the subcircuit for the symbol's pin [number]; the letter keeps pin 0 from being ground. */
        private fun node(number: String) = "n${identifier(number)}"

        /** [text] with every byte but ASCII letters and digits as `_XX`, so that no two texts give the same name. */
        private fun identifier(text: String): String = buildString {
            for (byte in text.encodeToByteArray()) {
                val character = byte.toInt().toChar()
                if (character.isAsciiLetter() ||
                    character in '0'..'9'
                ) {
                    append(character)
                } else {
                    append("_${byte.toHexString(HexFormat.UpperCase)}")
                }
            }
        }

        /** The FNV-1a hash of [text], the same on every machine. */
        private fun hash(text: String): ULong =
            text.encodeToByteArray().fold(FNV_START) { hash, byte -> (hash xor byte.toUByte().toULong()) * FNV_FACTOR }

        private const val FNV_START = 14695981039346656037uL
        private const val FNV_FACTOR = 1099511628211uL
    }
}
