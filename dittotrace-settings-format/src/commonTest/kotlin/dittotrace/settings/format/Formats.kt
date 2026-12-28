package dittotrace.settings.format

import dittotrace.board.rules.BoardCheck
import dittotrace.files.Json
import dittotrace.model.Severity
import dittotrace.schematic.PinType
import dittotrace.schematic.checks.Check
import dittotrace.schematic.checks.PinRules
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

private const val PLACES = 6

private fun word(severity: Severity) = when (severity) {
    Severity.IGNORED -> "ignore"
    Severity.WARNING -> "warning"
    else -> "error"
}

val BOARD_FORMAT = BoardSettingsFormat(
    CheckNames(
        BoardCheck.entries.associate { it.key to word(it.usual) },
        mapOf("text_thickness" to BoardCheck.LINE_WIDTH.key, "hole_near_hole" to BoardCheck.HOLE_TO_HOLE.key),
    ),
)

val PROJECT_FORMAT = ProjectSettingsFormat(
    CheckNames(Check.entries.groupBy { it.key }.mapValues { word(it.value.last().usual) }),
    PinType.entries.map { it.name.lowercase().replace('_', ' ') },
    PinType.entries.map { a ->
        PinType.entries.map { b ->
            listOf(
                Severity.IGNORED,
                Severity.WARNING,
                Severity.ERROR,
            ).indexOf(PinRules.USUAL[a, b])
        }
    },
)

fun written(settings: BoardSettings): String = YamlWriter(PLACES).also { BOARD_FORMAT.write(it, settings) }.toByteArray().decodeToString()

fun boardSettings(file: String): BoardSettings {
    val reader = BOARD_FORMAT.reader()
    if (file.isNotEmpty()) {
        YamlNode.of(file.encodeToByteArray(), PLACES).entries { key, node -> if (!reader.read(key, node)) node.unknown(key) }
    }
    return reader.settings()
}

fun writtenOfProject(settings: Json.Object): String =
    YamlWriter(PLACES).also { PROJECT_FORMAT.write(it, settings) }.toByteArray().decodeToString()

fun projectSettings(file: String): Json.Object {
    val reader = PROJECT_FORMAT.reader()
    if (file.isNotEmpty()) {
        YamlNode.of(file.encodeToByteArray(), PLACES).entries { key, node -> if (!reader.read(key, node)) node.unknown(key) }
    }
    return reader.settings()
}
