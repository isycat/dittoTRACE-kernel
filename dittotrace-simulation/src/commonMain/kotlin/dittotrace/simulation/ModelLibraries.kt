package dittotrace.simulation

/** A model with the [name] that its library knows it by; empty for one that comes from no library. */
class NamedModel(val name: String, val model: Model)

/** Makes the models of a schematic's parts, and reads each library they name once. */
class ModelLibraries(private val files: LibraryFiles) {
    private val byName = HashMap<String, Found>()
    private val byPath = HashMap<String, SpiceLibrary>()

    /** The libraries read so far, by the paths of their files. */
    val libraries: List<SpiceLibrary> get() = byPath.values.sortedBy { it.path }

    /**
     * The library that [path] names; null where there is none. That, and anything wrong in the library, gives lines of
     * [problems] each time it is asked for.
     */
    fun library(path: String, problems: MutableList<String>): SpiceLibrary? {
        val found = byName.getOrPut(path) { read(path) }
        problems += found.problems
        return found.library
    }

    private fun read(path: String): Found {
        val file = files.find(path, null) ?: return Found(null, listOf("Simulation model library not found at '$path'"))
        if (file.path.endsWith(
                IBIS,
                ignoreCase = true,
            )
        ) {
            return Found(null, listOf("'${file.path}' is an IBIS library, which is not supported"))
        }
        val library = byPath.getOrPut(file.path) { SpiceLibrary.read(file, files) }
        return Found(library, library.problems)
    }

    private class Found(val library: SpiceLibrary?, val problems: List<String>)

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
