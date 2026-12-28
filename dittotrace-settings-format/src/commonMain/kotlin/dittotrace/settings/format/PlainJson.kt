package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** Writes [json], whatever it says, as entries and items. What is empty is left out, and numbers stand as they do in the project file. */
internal fun YamlWriter.plain(key: String, json: Json) {
    val word = json.word
    when {
        word != null -> line(key) { word(word) }
        json is Json.Text -> text(key, json.value)
        json is Json.Array -> section(key) { items(json) }
        json is Json.Object -> section(key) { members(json) }
    }
}

/** What stands for a value that is no text and has no parts. */
private val Json.word: String?
    get() = when (this) {
        Json.Null -> "null"
        is Json.Flag -> value.toString()
        is Json.Number -> text
        else -> null
    }

internal fun YamlWriter.members(json: Json.Object) {
    for (name in json.members.keys.sorted()) plain(name, json.members.getValue(name))
}

private fun YamlWriter.items(json: Json.Array) {
    for (value in json.items) {
        val word = value.word
        when {
            word != null -> lineItem { word(word) }
            value is Json.Text -> textItem(value.value)
            value is Json.Array -> textsItem(value.items.map { (it as? Json.Text)?.value ?: it.word.orEmpty() })
            value is Json.Object -> item { members(value) }
        }
    }
}

private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

/** Reads what [plain] wrote. */
internal fun YamlNode.plain(): Json = when {
    isList -> Json.Array(list { it.plain() })
    hasEntries -> Json.Object(map { it.plain() })
    else -> {
        val text = text()
        when {
            isQuoted -> Json.Text(text)
            text == "null" -> Json.Null
            text == "true" || text == "false" -> Json.Flag(text == "true")
            NUMBER.matches(text) -> Json.Number(text)
            else -> Json.Text(text)
        }
    }
}

/** Whether nothing is said by this. */
internal val Json.isNothing: Boolean
    get() = when (this) {
        Json.Null -> true
        is Json.Object -> members.isEmpty()
        is Json.Array -> items.isEmpty()
        else -> false
    }

/** This without what is empty in it, and without what [usual] says too. */
internal fun Json.Object.without(usual: Json.Object?): Json.Object {
    val kept = LinkedHashMap<String, Json>()
    for ((name, value) in members) {
        val other = usual?.members?.get(name)
        val rest = when (value) {
            is Json.Object -> value.without(other as? Json.Object)
            is Json.Array -> Json.Array(value.items.map { if (it is Json.Object) it.without(null) else it })
            else -> value
        }
        if (!rest.isNothing && !rest.isSameAs(other)) kept[name] = rest
    }
    return Json.Object(kept)
}

/** Whether both say the same, however their numbers are written. */
internal fun Json.isSameAs(other: Json?): Boolean = when (this) {
    is Json.Number -> other is Json.Number && value == other.value
    is Json.Array -> other is Json.Array && items.size == other.items.size && items.indices.all { items[it].isSameAs(other.items[it]) }
    is Json.Object ->
        other is Json.Object && members.keys == other.members.keys &&
            members.all { (name, value) -> value.isSameAs(other.members[name]) }
    else -> this == other
}
