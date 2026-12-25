package dittotrace.files

import dittotrace.syntax.SyntaxError

/** What the `.json` file of a design block says of it. The block itself is a schematic, a board or both, in files beside that. */
data class DesignBlockInfo(val description: String = "", val keywords: String = "", val fields: Map<String, String> = emptyMap())

/** The files of the design block called [name] in the library at [path]. */
class DesignBlockFiles(path: String, name: String) {
    private val start = "$path/$name.kicad_block/$name"
    val info: String = "$start.json"
    val schematic: String = "$start.kicad_sch"
    val board: String = "$start.kicad_pcb"
}

/** Reads a `.json` file of a design block. One that makes no sense throws a [SyntaxError]. */
fun readDesignBlockInfo(file: ByteArray): DesignBlockInfo {
    val json = Json.parse(file.decodeToString()) as? Json.Object ?: Json.Object(emptyMap())
    val fields = json.members("fields").mapNotNull { (name, value) -> (value as? Json.Text)?.let { name to it.value } }
    return DesignBlockInfo(json.text("description").orEmpty(), json.text("keywords").orEmpty(), fields.toMap())
}

fun writeDesignBlockInfo(info: DesignBlockInfo): ByteArray = Json.Object(
    mapOf(
        "description" to Json.Text(info.description),
        "keywords" to Json.Text(info.keywords),
        "fields" to Json.Object(info.fields.mapValues { Json.Text(it.value) }),
    ),
).format().encodeToByteArray()
