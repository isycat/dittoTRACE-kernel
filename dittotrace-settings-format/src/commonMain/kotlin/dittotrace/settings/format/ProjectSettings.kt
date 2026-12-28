package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

private const val PIN_MAP = "erc.pin_map"
private const val SEVERITIES_OF_SHEETS = "erc.rule_severities"
private const val COMPARING = SCHEMATIC + "compare_symbols."

/** Writes and reads what the schematic and all boards of a project share. The [checks] are those that schematics know. */
class ProjectSettingsFormat(private val checks: CheckNames, pinTypes: List<String>, usualPinRules: List<List<Int>>) {
    private val pins = PinRuleLines(pinTypes, usualPinRules)

    /** Writes all of [settings] but the top sheets and the faults that are accepted, which are not in it. */
    fun write(yaml: YamlWriter, settings: Json.Object) {
        val left = SettingsLeft(settings)
        with(yaml) {
            namesAndNets(left)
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
            "schematic checks" -> node.severities(into, SEVERITIES_OF_SHEETS)
            "pins together" -> into[PIN_MAP] = pins.read(node)
            else -> return node.nameOrNet(key, into) || readOfSchematic(key, node, into)
        }
        return true
    }

    private fun readOfSchematic(key: String, node: YamlNode, into: SettingsRead): Boolean {
        when (key) {
            "field names" -> into[FIELD_NAMES] = node.fieldNames()
            "variants" -> into[VARIANTS] = node.variants()
            "bus names" -> into[BUSES] = node.listsByName()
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
