package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** What a project file says, of which each part is taken once. What is left at the end is what this format has no words for. */
class SettingsLeft(settings: Json.Object) {
    var settings: Json.Object = settings
        private set

    operator fun get(path: String): Json? = settings[path]

    fun drop(path: String) {
        settings = settings.without(path)
    }

    fun put(path: String, value: Json) {
        settings = settings.with(path, value)
    }

    /** What [read] makes of what is at [path], which is taken then. Where that gives null it stays. */
    inline fun <T : Any> take(path: String, read: (Json) -> T?): T? = get(path)?.let(read)?.also { drop(path) }
}

/** The settings of a project file as they are read, in the form that KiCad has for them. */
class SettingsRead {
    var settings: Json.Object = Json.Object(emptyMap())
        private set

    operator fun set(path: String, value: Json) {
        settings = settings.with(path, value)
    }

    operator fun get(path: String): Json? = settings[path]
}

/** This with all that [other] says. */
internal fun Json.Object.withAll(other: Json.Object): Json.Object {
    val all = LinkedHashMap(members)
    for ((name, value) in other.members) {
        val mine = all[name]
        all[name] = if (mine is Json.Object && value is Json.Object) mine.withAll(value) else value
    }
    return Json.Object(all)
}

/** Writes below [key] what [left] has at [prefix] of the settings in [table]. */
internal fun YamlWriter.settings(key: String, table: SettingTable, left: SettingsLeft, prefix: String) = section(key) {
    for (setting in table.all) taken(setting, left, prefix)
}

private fun <T : Any> YamlWriter.taken(setting: Setting<T>, left: SettingsLeft, prefix: String) {
    val value = left.take(prefix + setting.path) { setting.value(it) } ?: return
    if (value != setting.usual) setting.write(this, value)
}

internal fun YamlNode.settings(table: SettingTable, into: SettingsRead, prefix: String) = entries { key, node ->
    val setting = table.find(key) ?: node.unknown(key)
    into[prefix + setting.path] = setting.read(node)
}

/** Puts the usual value of each setting of [table] at [prefix] that nothing is said of, as KiCad has values of its user for them. */
internal fun SettingsRead.fillUp(table: SettingTable, prefix: String) {
    for (setting in table.all) if (get(prefix + setting.path) == null) setting.usualJson?.let { set(prefix + setting.path, it) }
}
