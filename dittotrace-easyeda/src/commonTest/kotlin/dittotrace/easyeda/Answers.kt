package dittotrace.easyeda

/** Answers as EasyEDA writes them, about parts that are made up. */
internal object Answers {
    private fun quoted(shapes: List<String>) = shapes.joinToString { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }

    private fun symbol(shapes: List<String>) = """{"head": {"x": 400, "y": 300, "c_para": {"pre": "U?", "name": "MADE/UP",
        "package": "MADE-2", "Manufacturer": "ALPHA(阿尔法)", "Manufacturer Part": "MU-1", "BOM_Supplier Part": "C901"}},
        "shape": [${quoted(shapes)}]}"""

    fun part(footprint: List<String>, units: List<List<String>> = listOf(PINS)): String {
        val parts = if (units.size > 1) units.joinToString { """{"dataStr": ${symbol(it)}}""" } else ""
        return """{"success": true, "code": 0, "result": {"title": "MADE/UP", "description": "null", "lcsc": {"number": "C901"},
            "dataStr": ${symbol(if (units.size > 1) emptyList() else units[0])}, "subparts": [$parts],
            "packageDetail": {"title": "MADE-2", "dataStr": {"head": {"x": "4000", "y": 3000,
            "c_para": {"link": "https://example.org/mu1.pdf"}}, "shape": [${quoted(footprint)}]}}}}"""
    }

    const val NOTHING = """{"success": false, "code": 404, "message": "not there"}"""

    fun pin(number: Int, x: Int, y: Int, turn: Int, line: String, type: Int = 0, marks: String = "0~0~0^^0~M 0 0") =
        "P~show~$type~$number~$x~$y~$turn~gge$number~0^^$x~$y^^M $x $y $line~#880000^^1~0~0~0~N$number~start~~~#0000FF" +
            "^^1~0~0~0~$number~end~~~#0000FF^^$marks"

    val PINS = listOf(
        "R~370~270~2~2~60~40~#880000~1~0~none~gge1~0~",
        "E~375~275~1.5~1.5~#880000~1~0~#880000~gge2~0",
        pin(1, 360, 280, 180, "h 10", type = 1),
        pin(2, 440, 290, 0, "h -10", marks = "1~0~0^^1~M 0 0"),
        pin(3, 400, 260, 90, "v 10", type = 4),
        pin(4, 400, 320, 270, "v -10", type = 2),
    )
}
