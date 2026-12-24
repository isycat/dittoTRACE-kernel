package dittotrace.simulation

/** A library's text and the full path it was found at. */
class LibraryFile(val path: String, val text: String)

/** Finds the files of model libraries; a host has the folders to look in. */
fun interface LibraryFiles {
    /** The file that [path] names, looked for beside the library [from] too when another library names it; null for none. */
    fun find(path: String, from: String?): LibraryFile?
}

/** The models of a SPICE library and of the files it includes, each made the first time it is asked for. */
class SpiceLibrary private constructor(val path: String, private val units: List<SpiceUnit>, val problems: List<String>) {
    private val byName = HashMap<String, Int>().also { map ->
        units.forEachIndexed { i, unit -> map.getOrPut(unit.name.lowercase()) { i } }
    }
    private val models = HashMap<String, Model>()

    /** The names of the models in the order they are defined. */
    val names: List<String> get() = units.map { it.name }

    /** The first model called [name], whatever the case of its letters; null for none. */
    fun find(name: String): Model? {
        val key = name.lowercase()
        val unit = units[byName[key] ?: return null]
        return models.getOrPut(key) { modelOf(unit, emptySet()) }
    }

    /** The model that [unit] defines, where [children] are the models that take it as their parent. */
    private fun modelOf(unit: SpiceUnit, children: Set<String>): Model = when (unit) {
        is SpiceUnit.Device -> device(unit)
        is SpiceUnit.Subcircuit -> subcircuit(unit)
        is SpiceUnit.KindOf -> kindOf(unit, children + unit.name.lowercase())
        else -> Model(ModelType.RAWSPICE, ModelShape.FALLBACK, code = unit.code)
    }

    private fun device(unit: SpiceUnit.Device): Model {
        val type = spiceType(unit.type, unit.parameters)
        return if (type.family ==
            null
        ) {
            fallback(type, unit)
        } else {
            orFallback(Model(type, code = unit.code), unit) { setAll(unit.parameters) }
        }
    }

    private fun kindOf(unit: SpiceUnit.KindOf, children: Set<String>): Model {
        val parentName = unit.parent.lowercase()
        val parent = byName[parentName]?.takeIf { parentName !in children }?.let { modelOf(units[it], children) }
        if (parent == null) return fallback(ModelType.NONE, unit)
        if (parent.type.family == null) return fallback(parent.type, unit)
        return orFallback(Model(parent.type, code = unit.code), unit) {
            for (i in 0 until minOf(parent.parameters.size, parameters.size)) if (parent.value(i).isNotEmpty()) setValue(i, parent.value(i))
            setAll(unit.parameters)
        }
    }

    private fun subcircuit(unit: SpiceUnit.Subcircuit): Model {
        val parameters = unit.parameters.map { (name, default) -> Parameter(name, default = default, isOnItem = true) }
        val model = Model(ModelType.SUBCKT, parameters = ParameterTable(parameters), code = unit.code)
        unit.pins.forEachIndexed { i, pin -> model.addPin(ModelPin(pin, "${i + 1}")) }
        return model
    }

    private fun fallback(type: ModelType, unit: SpiceUnit) = Model(type, ModelShape.FALLBACK, code = unit.code)

    /** [model] once [read] has filled it; where its text has something unknown, one that leaves all of it to SPICE. */
    private inline fun orFallback(model: Model, unit: SpiceUnit, read: Model.() -> Unit): Model = try {
        model.apply(read)
    } catch (_: ModelProblem) {
        fallback(model.type, unit)
    }

    private fun Model.setAll(parameters: SpicePairs) {
        for ((name, value) in parameters) setFromSpice(name, value)
    }

    companion object {
        /** Reads the library in [file] and all that it includes. What cannot be read is in the library's problems. */
        fun read(file: LibraryFile, files: LibraryFiles): SpiceLibrary {
            val units = mutableListOf<SpiceUnit>()
            val problems = mutableListOf<String>()
            readInto(file, files, emptySet(), units, problems)
            return SpiceLibrary(file.path, units, problems)
        }

        private fun readInto(
            file: LibraryFile,
            files: LibraryFiles,
            outer: Set<String>,
            units: MutableList<SpiceUnit>,
            problems: MutableList<String>,
        ) {
            val found =
                try {
                    SpiceReader(file.text).read()
                } catch (e: SpiceSyntaxProblem) {
                    problems += "${file.path}:${file.text.lineAt(e.at)}: ${e.message}"
                    return
                }
            val open = outer + file.path
            for (unit in found) {
                if (unit !is SpiceUnit.Include) {
                    units += unit
                    continue
                }
                val included = files.find(unit.name, file.path)
                when {
                    included == null -> problems += "Simulation model library not found at '${unit.name}'"
                    included.path !in open -> readInto(included, files, open, units, problems)
                }
            }
        }

        private fun String.lineAt(at: Int): Int = 1 + (0 until minOf(at, length)).count { this[it] == '\n' }
    }
}

/** The type that a `.model` line names with the word [name] and its [parameters]; [ModelType.RAWSPICE] where it is not known. */
internal fun spiceType(name: String, parameters: SpicePairs): ModelType {
    val word = name.uppercase()
    if (word.startsWith(VDMOS)) return if ("PCHAN" in word) ModelType.PMOS_VDMOS else ModelType.NMOS_VDMOS
    val candidates = ModelType.entries.filter { it.model.isNotEmpty() && !it.model.startsWith(VDMOS) && word.startsWith(it.model) }
    candidates.firstOrNull { it.level.isEmpty() }?.let { return it }
    val level = parameters.lastOrNull { it.first.equals("level", ignoreCase = true) }?.second.orEmpty()
    val version = parameters.lastOrNull { it.first.equals("version", ignoreCase = true) }?.second.orEmpty()
    return candidates.firstOrNull {
        it.version == version &&
            (it.level == level.substringBefore('.') || (it.isDefaultLevel && level.isEmpty()))
    }
        ?: ModelType.RAWSPICE
}

private const val VDMOS = "VDMOS"

/** Sets the parameter [name] of a device to a [value] in SPICE's notation, as its `.model` line does. */
private fun Model.setFromSpice(name: String, value: String) {
    val key = name.lowercase()
    if (key in PARTS_OF_TYPE) return
    val index = parameters.modelIndexOf(key)
    if (index >= 0) return setValue(index, value, Notation.SPICE)
    if (key !in notes()) throw ModelProblem("Unknown simulation model parameter '$name'")
}

private val PARTS_OF_TYPE = setOf("level", "version")

/** Parameters that other simulators' libraries hold, and that change nothing here. */
private fun Model.notes(): Set<String> = when (type) {
    ModelType.D -> DIODE_NOTES
    ModelType.NPN_GUMMELPOON, ModelType.PNP_GUMMELPOON -> GUMMEL_POON_NOTES
    ModelType.NPN_VBIC, ModelType.PNP_VBIC, ModelType.NPN_HICUM2, ModelType.PNP_HICUM2 -> TRANSISTOR_NOTES
    ModelType.NMOS_VDMOS, ModelType.PMOS_VDMOS -> VDMOS_NOTES
    else -> NOTES
}

private val NOTES = setOf("mfg", "type")
private val DIODE_NOTES = NOTES + setOf("perim", "isw", "ns", "rsw", "cjsw", "vjsw", "mjsw", "fcs")
private val TRANSISTOR_NOTES = NOTES + setOf("icrating", "vceo")
private val GUMMEL_POON_NOTES = TRANSISTOR_NOTES + setOf("bvcbo", "nbvcbo", "tbvcbo1", "tbvcbo2", "bvbe", "ibvbe", "nbvbe")
private val VDMOS_NOTES = NOTES + setOf("vds", "ron", "qg")
