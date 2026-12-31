package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

/** The checks that a project can say something about: what each comes to where it does not, and what older files called them. */
class CheckNames(internal val usual: Map<String, String>, internal val olderNames: Map<String, String> = emptyMap())

private val VALUES = setOf("ignore", "warning", "error")

/** Writes how much the faults that checks find matter, for those where it is not as usual. */
internal fun YamlWriter.severities(key: String, left: SettingsLeft, path: String, names: CheckNames) {
    val all = (left[path] as? Json.Object)?.members ?: return
    val said = HashMap<String, String>()
    for (isOlder in listOf(false, true)) {
        for ((name, value) in all) {
            val severity = (value as? Json.Text)?.value?.takeIf { it in VALUES }
            if (severity == null || '.' in name || (name in names.olderNames) != isOlder) continue
            left.drop("$path.$name")
            // The name of today counts where both are there.
            said.getOrPut(names.olderNames[name] ?: name) { severity }
        }
    }
    section(key) { for ((name, value) in said.toSortedMap()) if (names.usual[name] != value) text(name.replace('_', ' '), value) }
}

private fun <T> Map<String, T>.toSortedMap(): Map<String, T> = keys.sorted().associateWith(::getValue)

internal fun YamlNode.severities(into: SettingsRead, path: String) = entries { key, node ->
    val value = node.text()
    if (value !in VALUES) node.fail("This can be ${VALUES.joinToString()}")
    into[path + "." + key.replace(' ', '_')] = Json.Text(value)
}
