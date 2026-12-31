package dittotrace.schematic.format

import dittotrace.drawing.StyledText
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.NOTES
import dittotrace.drawing.format.face
import dittotrace.drawing.format.lined
import dittotrace.drawing.format.notes
import dittotrace.geometry.Point
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.read
import dittotrace.yaml.write

internal const val FIELDS = "fields"
internal const val TEXTS = "texts"

/** How a field stands that nothing is said about: out of sight, at the place of its owner. */
internal fun unsaidField(name: String, kind: FieldKind): Field = Field(kind, name, StyledText("", USUAL_TEXT), isVisible = false)

/** Writes what each of the [fields] says, but for those that [isSaid] elsewhere. Empty ones of the [fixed] kinds go without saying. */
internal fun YamlWriter.fieldTexts(fields: List<Field>, fixed: List<FieldKind>, isSaid: (Field) -> Boolean) = section(FIELDS) {
    for (field in fields) if (!isSaid(field) && !(field.kind in fixed && field.text.isEmpty())) text(field.name, field.text)
}

/** Writes where the texts of the [fields] stand, counted from [origin], where that is not as [usual] says. */
internal fun YamlWriter.fieldPlaces(fields: List<Field>, origin: Point, usual: (Field) -> Field?) = section(TEXTS) {
    for (field in fields) fieldPlace(field.copy(at = field.at - origin), usual(field))
}

private fun LineValues.set(field: Field) {
    this[FieldForm.at] = field.at
    FieldForm.look.set(this, field.content.format)
    say(FieldForm.isHidden, !field.isVisible)
    say(FieldForm.isNameShown, field.isNameShown)
    say(FieldForm.staysPut, !field.canAutoplace)
    say(FieldForm.isPrivate, field.isPrivate)
}

private fun YamlWriter.fieldPlace(field: Field, usual: Field?) {
    val values = LineValues(FieldForm).also { it.set(field) }
    val content = field.content
    val hasMore = content.format.face != null || content.link.isNotEmpty() || field.properties.isNotEmpty()
    val isPlain = content.link.isEmpty() && field.properties.isEmpty() && content.format.face == usual?.content?.format?.face
    if (usual != null && isPlain && values.saysSameAs(LineValues(FieldForm).also { it.set(usual) })) return
    if (!hasMore) return line(field.name) { write(values) }
    section(field.name) {
        line(LINE) { write(values) }
        face(content)
        notes(field.properties)
    }
}

/** Reads the fields called [names], whose texts [texts] has, and whose places are in [places] or else as [usual] says. */
internal fun readFields(
    names: Collection<String>,
    texts: Map<String, String>,
    places: YamlNode?,
    origin: Point,
    usual: (String) -> Field,
): List<Field> {
    val said = HashMap<String, YamlNode>()
    places?.entries { key, node ->
        if (key !in names) node.unknown(key)
        said[key] = node
    }
    return names.map { name ->
        val plain = usual(name)
        val field = said[name]?.field(name, plain.kind) ?: plain
        field.copy(at = field.at + origin).withText(texts[name].orEmpty())
    }
}

private fun YamlNode.field(name: String, kind: FieldKind): Field {
    val values = LineValues(FieldForm)
    var face: String? = null
    var link = ""
    var notes = emptyMap<String, String>()
    lined({ key, node ->
        when (key) {
            "font" -> face = node.text()
            "link" -> link = node.text()
            NOTES -> notes = node.notes()
            else -> node.unknown(key)
        }
    }) { line ->
        line.read(values)
        line.finish()
    }
    return Field(
        kind,
        name,
        StyledText("", FieldForm.look.format(values, face), link),
        checkNotNull(values[FieldForm.at]),
        FieldForm.isPrivate in values,
        FieldForm.isHidden !in values,
        FieldForm.isNameShown in values,
        FieldForm.staysPut !in values,
        notes,
    )
}
