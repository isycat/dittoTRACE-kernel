package dittotrace.schematic.format

import dittotrace.drawing.StyledText
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FileOrder
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.face
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.values
import dittotrace.model.NATURAL_ORDER
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.write

/** The lists of labels, by the kind of those in them. */
internal val LABELS = mapOf(
    "labels" to Label.Kind.LOCAL,
    "global labels" to Label.Kind.GLOBAL,
    "sheet labels" to Label.Kind.HIERARCHICAL,
    "directives" to Label.Kind.DIRECTIVE,
)

private const val LABEL = "label"
private const val PAGES = "\${INTERSHEET_REFS}"
private val PAGE_FIELD = checkNotNull(FieldKind.INTERSHEET_REFERENCES.fixedName)

/** Whether the names of these labels stand around the height of their point, and not above it. */
private val Label.Kind.isMiddle: Boolean get() = this == Label.Kind.GLOBAL || this == Label.Kind.HIERARCHICAL

/** Writes the lists of the [labels], with the ids of those that are [named] elsewhere. */
internal fun YamlWriter.labels(labels: List<Label>, named: Set<Uuid>) {
    val byKind = labels.groupBy { it.kind }
    val order = FileOrder<Label>(compareBy<Label, String>(NATURAL_ORDER) { it.text }.thenBy { it.at }) { label ->
        YamlWriter(PLACES).also { it.item { label(label, emptySet()) } }.toByteArray()
    }
    for ((key, kind) in LABELS) list(key, order.sorted(byKind[kind].orEmpty())) { item { label(it, named) } }
}

/** How the pages that a global label is on stand where nothing is said. */
private fun usualPages(label: Label): Field = unsaidField(PAGE_FIELD, FieldKind.INTERSHEET_REFERENCES)
    .let { it.copy(content = StyledText(PAGES, label.spin.applyTo(USUAL_TEXT))) }

private fun YamlWriter.label(label: Label, named: Set<Uuid>) {
    val kind = label.kind
    if (kind != Label.Kind.DIRECTIVE || label.text.isNotEmpty()) text(LABEL, label.text)
    val form = LabelForm
    val values = valuesOf(label, form, named)
    values[form.at] = label.at
    values[form.spin] = label.spin
    values.say(form.shape, label.shape, kind.shape)
    values.say(form.length, label.pinLength, Label.DEFAULT_PIN_LENGTH)
    val format = label.content.format
    values.say(form.isMiddle, !kind.isMiddle && format.vertical == VerticalAlign.CENTER)
    form.look.set(values, format.withoutSpin(kind.isMiddle))
    line("at") { write(values) }
    face(label.content)
    fieldTexts(label.fields, emptyList()) { kind == Label.Kind.GLOBAL && it.name == PAGE_FIELD && it.text == PAGES }
    if (label.areFieldsAutoplaced) flag(AUTO_TEXTS, true)
    fieldPlaces(label.fields, label.at) {
        if (kind == Label.Kind.GLOBAL && it.name == PAGE_FIELD) usualPages(label) else unsaidField(it.name, it.kind)
    }
    notes(label.properties)
}

/** Reads a label on the sheet [sheet]. */
internal fun YamlNode.label(kind: Label.Kind, sheet: Uuid, ids: GivenIds): Label {
    val entries = Entries(this)
    val text = if (kind == Label.Kind.DIRECTIVE) entries.text(LABEL) else entries.need(LABEL).text()
    val form = LabelForm
    val values = entries.need("at").values(LineValues(form))
    val at = checkNotNull(values[form.at])
    val said = form.look.format(values, entries.take("font")?.text())
    val format = checkNotNull(values[form.spin]).format(said, kind.isMiddle, form.isMiddle in values)
    val id = values[form.id] ?: IdMixer(IdMixer.Kind.LABEL).add(sheet).add(kind.ordinal).add(at).add(text).id()
    val label = Label(
        ids.unique(id),
        kind,
        StyledText(text, format, entries.text("link")),
        at,
        values[form.shape] ?: kind.shape,
        areFieldsAutoplaced = entries.flag(AUTO_TEXTS),
        pinLength = values[form.length] ?: Label.DEFAULT_PIN_LENGTH,
        isLocked = form.isLocked in values,
    )
    val texts = entries.take(FIELDS)?.map { it.text() }.orEmpty()
    val own = if (kind == Label.Kind.GLOBAL) mapOf(PAGE_FIELD to PAGES) else emptyMap()
    val fields = readFields((own + texts).keys, own + texts, entries.take(TEXTS), at) {
        if (it in own) usualPages(label) else unsaidField(it, FieldKind.USER)
    }
    return label.copy(fields = fields, properties = entries.notes()).also { entries.finish() }
}
