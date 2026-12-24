package dittotrace.simulation

/** A model with the [name] that its library knows it by; empty for one that comes from no library. */
class NamedModel(val name: String, val model: Model)

/** Makes the models of a schematic's parts, and reads each library they name once. */
class ModelLibraries(private val files: LibraryFiles) {
    private val byName = HashMap<String, SpiceLibrary?>()
    private val byPath = HashMap<String, SpiceLibrary>()

    /** The libraries read so far, by the paths of their files. */
    val libraries: List<SpiceLibrary> get() = byPath.values.sortedBy { it.path }

    /** The library that [path] names; null where there is none, which gives a line of [problems] as anything wrong in it does. */
    fun library(path: String, problems: MutableList<String>): SpiceLibrary? {
        if (path in byName) return byName[path]
        val file = files.find(path, null)
        val library =
            when {
                file == null -> null.also { problems += "Simulation model library not found at '$path'" }
                file.path.endsWith(IBIS, ignoreCase = true) -> null.also {
                    problems +=
                        "'${file.path}' is an IBIS library, which is not supported"
                }
                else -> byPath.getOrPut(file.path) { SpiceLibrary.read(file, files).also { problems += it.problems } }
            }
        byName[path] = library
        return library
    }

    /** The model of the symbol that [input] describes. Raw SPICE code is taken for a model where [allowsRaw] says so. */
    fun model(input: ModelInput, allowsRaw: Boolean, problems: MutableList<String>): NamedModel {
        val inferred = inferredFields(input)
        return model(inferred ?: input.fields, input.allPins, allowsRaw, problems).also { it.model.keepInValue(inferred != null) }
    }

    /** The model that [fields] describe for a symbol with the pins [numbers]. */
    fun model(fields: ModelFields, numbers: List<String>, allowsRaw: Boolean, problems: MutableList<String>): NamedModel {
        val path = fields.text(ModelField.LIBRARY)
        val name = fields.text(ModelField.NAME)
        if (path.isEmpty()) return NamedModel(name, modelFrom(fields, numbers, allowsRaw, problems))
        val library = library(path, problems)
        val base = if (name.isEmpty()) null else library?.find(name)
        when {
            name.isEmpty() -> problems += "Error loading simulation model: no '${ModelField.NAME}' field"
            base == null && library != null ->
                problems += "Error loading simulation model: could not find base model '$name' in library '${library.path}'"
        }
        return NamedModel(name.ifEmpty { "unknown" }, modelFrom(base, fields, numbers, problems))
    }

    private companion object {
        const val IBIS = "ibs"
    }
}
