package dittotrace.settings.format

import dittotrace.files.Json
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter

private val WORDS = listOf("fine", "warning", "error")

/** Writes and reads which [types] of pins may be on one net, where that is not as [usual]: a number for each pair of types. */
internal class PinRuleLines(private val types: List<String>, private val usual: List<List<Int>>) {
    fun write(yaml: YamlWriter, left: SettingsLeft, path: String) {
        val rows = left.take(path, ::rows) ?: return
        yaml.section("pins together") {
            for ((i, type) in types.withIndex()) {
                section(type) { for ((j, other) in types.withIndex()) if (rows[i][j] != usual[i][j]) text(other, WORDS[rows[i][j]]) }
            }
        }
    }

    /** The numbers of a map that is whole. In any other KiCad takes the usual ones. */
    private fun rows(json: Json): List<List<Int>>? = (json as? Json.Array)?.items?.map { row ->
        (row as? Json.Array)?.items?.map { ((it as? Json.Number)?.value ?: return null).toInt() } ?: return null
    }?.takeIf { rows -> rows.size == types.size && rows.all { row -> row.size == types.size && row.all { it in WORDS.indices } } }

    fun read(node: YamlNode): Json {
        val rows = usual.map { it.toMutableList() }
        node.entries { type, others ->
            others.entries { other, value ->
                val rule = WORDS.indexOf(value.text())
                if (rule < 0) value.fail("This can be ${WORDS.joinToString()}")
                rows[index(type, others)][index(other, value)] = rule
            }
        }
        return Json.Array(rows.map { row -> Json.Array(row.map(Json::of)) })
    }

    private fun index(type: String, node: YamlNode) = types.indexOf(type).also { if (it < 0) node.fail("'$type' is no type of pin") }
}
