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
private const val PIN_MAP = "erc.pin_map"
private const val SEVERITIES_OF_SHEETS = "erc.rule_severities"
private const val COMPARING = SCHEMATIC + "compare_symbols."

/** Writes and reads what the schematic and all boards of a project share. The [checks] are those that schematics know. */
class ProjectSettingsFormat(private val checks: CheckNames, pinTypes: List<String>, usualPinRules: List<List<Int>>) {
    private val classes = ClassLines(ClassLookTable)
    private val pins = PinRuleLines(pinTypes, usualPinRules)

    /** Writes all of [settings] but the top sheets and the faults that are accepted, which are not in it. */
    fun write(yaml: YamlWriter, settings: Json.Object) {
        val left = SettingsLeft(settings)
        with(yaml) {
            textsByName("text variables", left, VARIABLES)
            classes.write(this, left)
            patterns(left, PATTERNS)
            listsByName("classes by labels", left, BY_LABELS)
            colors("net colors", left, COLORS)
            textsByName("chain classes", left, CHAIN_CLASSES)
            textsByName("chain net classes", left, CHAIN_NET_CLASSES)
            componentClasses(left)
            fieldNames(left)
            variants(left)
            buses(left)
            settings("numbering", NumberingTable, left, SCHEMATIC)
            usedReferences(left)
            settings("sheets look", SheetLookTable, left, SCHEMATIC)
            settings("same symbol", SameSymbolTable, left, COMPARING)
            severities("schematic checks", left, SEVERITIES_OF_SHEETS, checks)
            pins.write(this, left, PIN_MAP)
            plain(KICAD, left.settings.withoutVersions(SHARED_VERSIONS).without(USUAL_OF_PROJECT))
        }
    }

    /** The reader for one project. */
    fun reader(): ProjectSettingsReader = ProjectSettingsReader(this)

    internal fun read(key: String, node: YamlNode, into: SettingsRead): Boolean {
        when (key) {
            "text variables" -> into[VARIABLES] = node.textsByName()
            "net classes" -> into[CLASSES] = classes.read(node)
            "nets in classes" -> into[PATTERNS] = node.patterns()
            "classes by labels" -> into[BY_LABELS] = node.listsByName()
            "net colors" -> into[COLORS] = node.colors()
            "chain classes" -> into[CHAIN_CLASSES] = node.textsByName()
            "chain net classes" -> into[CHAIN_NET_CLASSES] = node.textsByName()
            "schematic checks" -> node.severities(into, SEVERITIES_OF_SHEETS)
            "pins together" -> into[PIN_MAP] = pins.read(node)
            else -> return readOfSchematic(key, node, into)
        }
        return true
    }

    private fun readOfSchematic(key: String, node: YamlNode, into: SettingsRead): Boolean {
        when (key) {
            "component classes" -> node.componentClasses(into)
            "field names" -> into[FIELD_NAMES] = node.fieldNames()
            "variants" -> into[VARIANTS] = node.variants()
            "buses" -> into[BUSES] = node.listsByName()
            "used references" -> into[USED] = Json.Text(node.texts().joinToString(","))
            "numbering" -> node.settings(NumberingTable, into, SCHEMATIC)
            "sheets look" -> node.settings(SheetLookTable, into, SCHEMATIC)
            "same symbol" -> node.settings(SameSymbolTable, into, COMPARING)
            else -> return false
        }
        return true
    }
}

/** Takes the entries of a project that are settings, one after another. */
class ProjectSettingsReader internal constructor(private val format: ProjectSettingsFormat) {
    private val read = SettingsRead()
    private var others: Json.Object = Json.Object(emptyMap())
    private var hasBusesInSheets = false

    /** Reads the entry at [key], and says whether it is one of these. */
    fun read(key: String, node: YamlNode): Boolean {
        when (key) {
            KICAD -> others = node.plain() as? Json.Object ?: node.fail("There should be entries here")
            BUSES_IN_SHEETS -> hasBusesInSheets = node.flag()
            else -> return format.read(key, node, read)
        }
        return true
    }

    fun settings(): Json.Object {
        read.fillUp(NumberingTable, SCHEMATIC)
        read.fillUp(SheetLookTable, SCHEMATIC)
        if (!hasBusesInSheets && read[BUSES] == null) read[BUSES] = Json.Object(emptyMap())
        return read.settings.withAll(others).withVersions(SHARED_VERSIONS)
    }
}
