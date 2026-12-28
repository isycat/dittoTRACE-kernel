package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

private const val VARIABLES = "text_variables"
private const val PATTERNS = "net_settings.netclass_patterns"
private const val BY_LABELS = "net_settings.netclass_assignments"
private const val COLORS = "net_settings.net_colors"
private const val CHAIN_CLASSES = "net_settings.net_chain_classes"
private const val CHAIN_NET_CLASSES = "net_settings.net_chain_netclasses"
private val LOOKS = ClassLines(ClassLookTable)

/** What of the settings that boards share has an effect on a board. */
private val ON_BOARDS = listOf(VARIABLES, "net_settings", "component_class_settings")

/** The settings of these, which all boards share, that a board keeps for itself once it is locked. */
fun Json.Object.toFreeze(): Json.Object = Json.Object(members.filterKeys { it in ON_BOARDS })

/** These settings, which all boards share, with those that a locked board has [frozen]. */
fun Json.Object.withFrozen(frozen: Json.Object): Json.Object = Json.Object(members.filterKeys { it !in ON_BOARDS } + frozen.members)

/** Writes the settings that [toFreeze] gave. */
fun YamlWriter.frozenSettings(key: String, settings: Json.Object) = section(key) {
    val left = SettingsLeft(settings)
    namesAndNets(left)
    plain(KICAD, left.settings.withoutVersions(SHARED_VERSIONS).without(null))
}

/** Reads what [frozenSettings] wrote. */
fun YamlNode.frozenSettings(): Json.Object {
    val read = SettingsRead()
    var others = Json.Object(emptyMap())
    entries { key, node ->
        when {
            key == KICAD -> others = node.plain() as? Json.Object ?: node.fail("There should be entries here")
            !node.nameOrNet(key, read) -> node.unknown(key)
        }
    }
    return read.settings.withAll(others).withVersions(SHARED_VERSIONS)
}

/** Writes the text variables, and what classes nets and parts are in. */
internal fun YamlWriter.namesAndNets(left: SettingsLeft) {
    textsByName("text variables", left, VARIABLES)
    LOOKS.write(this, left)
    patterns(left, PATTERNS)
    listsByName("classes by labels", left, BY_LABELS)
    colors("net colors", left, COLORS)
    textsByName("chain classes", left, CHAIN_CLASSES)
    textsByName("chain net classes", left, CHAIN_NET_CLASSES)
    componentClasses(left)
}

/** Reads the entry at [key], and says whether it is one that [namesAndNets] writes. */
internal fun YamlNode.nameOrNet(key: String, into: SettingsRead): Boolean {
    when (key) {
        "text variables" -> into[VARIABLES] = textsByName()
        "net classes" -> into[CLASSES] = LOOKS.read(this)
        "nets in classes" -> into[PATTERNS] = patterns()
        "classes by labels" -> into[BY_LABELS] = listsByName()
        "net colors" -> into[COLORS] = colors()
        "chain classes" -> into[CHAIN_CLASSES] = textsByName()
        "chain net classes" -> into[CHAIN_NET_CLASSES] = textsByName()
        "component classes" -> componentClasses(into)
        else -> return false
    }
    return true
}
