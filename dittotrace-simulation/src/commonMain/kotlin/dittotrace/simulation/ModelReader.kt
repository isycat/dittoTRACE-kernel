package dittotrace.simulation

/** The type that the fields name. Where they name none that is known, a line of [problems] says so if they hold a type. */
internal fun typeOf(fields: ModelFields, problems: MutableList<String>): ModelType {
    val device = fields.text(ModelField.DEVICE)
    val type = fields.text(ModelField.TYPE)
    if (device.isNotEmpty()) ModelType.entries.firstOrNull { it.word == type && it.device.word == device }?.let { return it }
    if (type.isNotEmpty()) problems += fields.symbolText { "No simulation model definition found$it." }
    return ModelType.NONE
}

private fun ModelFields.symbolText(text: (String) -> String) =
    text(this[ModelField.REFERENCE].orEmpty().let { if (it.isEmpty()) "" else " for symbol '$it'" })

/**
 * The model that the [fields] of a symbol with the pins [numbers] describe on their own. Text that cannot be read may still
 * be SPICE code: with [allowsRaw] it becomes a model of raw code, and otherwise a line of [problems].
 */
fun modelFrom(fields: ModelFields, numbers: List<String>, allowsRaw: Boolean, problems: MutableList<String>): Model {
    val model = Model(typeOf(fields, problems))
    try {
        model.read(fields, numbers)
        return model
    } catch (e: ModelProblem) {
        if (!allowsRaw) {
            problems += e.message.orEmpty()
            return model
        }
    }
    return Model.raw(fields.text(ModelField.PARAMETERS).ifEmpty { fields.text(ModelField.VALUE) }).also { raw ->
        noting(fields, problems) { raw.readPins(fields.text(ModelField.PINS)) }
    }
}

/** The model of a symbol that uses the library's model [base], with what its [fields] change; null for a base not found. */
fun modelFrom(base: Model?, fields: ModelFields, numbers: List<String>, problems: MutableList<String>): Model {
    val model = if (base == null) Model(typeOf(fields, problems), ModelShape.FALLBACK) else Model.basedOn(base)
    noting(fields, problems) { model.read(fields, numbers) }
    return model
}

private inline fun noting(fields: ModelFields, problems: MutableList<String>, read: () -> Unit) {
    try {
        read()
    } catch (e: ModelProblem) {
        problems += fields.symbolText { "Error reading simulation model$it: ${e.message}" }
    }
}
