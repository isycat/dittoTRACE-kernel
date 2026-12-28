package dittotrace.yaml

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PLACES = 6

private fun written(write: YamlWriter.() -> Unit) = YamlWriter(PLACES).apply(write).toByteArray().decodeToString()

private fun node(text: String) = YamlNode.of(text.encodeToByteArray(), PLACES)

/** What a file says, as lists, maps and texts. */
private fun tree(node: YamlNode): Any = when {
    node.isList -> node.list(::tree)
    node.hasEntries -> node.map(::tree)
    else -> node.text()
}

private fun tree(text: String) = tree(node(text))

private fun faultOf(text: String): String = assertFailsWith<YamlError> { tree(text) }.message.orEmpty()

class YamlTest {
    @Test
    fun aFileHasOneFormOnly() {
        val file = written {
            text("format", "dittotrace")
            line("at") { point(Point(1_500_000, -20)).word("turned").angle(Angle(-90.0)) }
            list("parts", listOf("C1", "C2")) {
                item {
                    text("part", it)
                    section("pads") { text("1", "GND") }
                }
            }
            list("tracks", listOf(1, 2)) { lineItem { word("front").whole(it.toLong()) } }
            section("nothing") { section("in it") { } }
            line("empty") { }
            texts("layers", listOf("front", "a, b", "10"))
            texts("none", emptyList())
            flag("locked", true)
        }
        val expected = """
            format: dittotrace
            at: 1.5,-0.00002 turned -90
            parts:
              - part: C1
                pads:
                  1: GND
              - part: C2
                pads:
                  1: GND
            tracks:
              - front 1
              - front 2
            layers: [front, 'a, b', '10']
            locked: true
        """.trimIndent() + "\n"
        assertEquals(expected, file)
        val back = tree(file) as Map<*, *>
        assertEquals(
            listOf(mapOf("part" to "C1", "pads" to mapOf("1" to "GND")), mapOf("part" to "C2", "pads" to mapOf("1" to "GND"))),
            back["parts"],
        )
        assertEquals(listOf("front", "a, b", "10"), back["layers"])
    }

    @Test
    fun textsThatYamlWouldTakeForMoreAreQuoted() {
        fun value(text: String) = written { text("k", text) }.removePrefix("k: ").removeSuffix("\n")
        val plain =
            listOf(
                "GND", "+3V3", "100nF", "Net-(C1-Pad2)", "/a/b", "a:b", "a#b", "10k", "it's",
                "ü µ Ω", "a \"b\"", "-a", "?x", "1u 10V", "😀",
            )
        for (text in plain) assertEquals(text, value(text))
        val quoted =
            listOf(
                "", "1.10", "100", "-5", "+5", "0x1F", "1e3", "12:30",
                "2026-12-28", "yes", "No", "null", "~", "a: b", "a #b", "- a", "-",
            )
        for (text in quoted + listOf("*x", "&x", "{x}", "[x", " a", "a ", "a:", "#a", "'a'", "@a", "%a", "|", ">", "---")) {
            assertEquals("'" + text.replace("'", "''") + "'", value(text), text)
        }
        assertEquals("\"a\\tb\\u0001\"", value("a\tb\u0001"))
        assertEquals("|-\n  a\n\n    b: c", value("a\n\n  b: c"))
        assertEquals("\"a \\nb\"", value("a \nb"))
    }

    @Test
    fun keysAreQuotedWhereYamlWouldChangeThem() {
        val file =
            written { section("pads") { for (key in listOf("1", "20", "0", "01", "1e3", "0x10", "no", "A1", "-", "3.3")) text(key, "x") } }
        assertEquals(
            "pads:|1: x|20: x|0: x|'01': x|'1e3': x|'0x10': x|'no': x|A1: x|'-': x|'3.3': x|",
            file.replace("\n  ", "|").replace("\n", "|"),
        )
    }

    @Test
    fun rowsOfTextEndWhereTheNextKeyOfAnItemStarts() {
        val file = "items:\n  - text: |-\n      a\n\n      b: c\n    at: x\n  - |-\n    d\n    e\n  - f\n"
        assertEquals(mapOf("items" to listOf(mapOf("text" to "a\n\nb: c", "at" to "x"), "d\ne", "f")), tree(file))
    }

    @Test
    fun keysCanRepeatWhereThatIsAllowed() {
        val seen = ArrayList<String>()
        node("a: 1\nb: 2\na: 3\n").entries(mayRepeat = true) { key, node -> seen += key + node.text() }
        assertEquals(listOf("a1", "b2", "a3"), seen)
    }

    @Test
    fun anyTextComesBack() {
        val random = Random(4)
        val marks =
            "ab1 .,:;#'\"\\-?|>&*!%@`{}[]~=<\n\t\r\u0000\u0085\u2028\uFEFFüΩ".toList().map { it.toString() } + listOf("😀", "\uD800")
        val texts = List(3000) { List(random.nextInt(7)) { marks.random(random) }.joinToString("") }.distinct()
        val file = written {
            for ((i, text) in texts.withIndex()) text("k$i", text)
            list("items", texts) { textItem(it) }
            texts("row", texts)
            section("keys") { for (text in texts) text(text, "x") }
        }
        val seen = HashMap<String, YamlNode>()
        YamlNode.of(file.encodeToByteArray(), PLACES).entries { key, node -> seen[key] = node }
        for ((i, text) in texts.withIndex()) assertEquals(text, seen.getValue("k$i").text())
        assertEquals(texts, seen.getValue("items").texts())
        assertEquals(texts, seen.getValue("row").texts())
        assertEquals(texts, seen.getValue("keys").map { it.text() }.keys.toList())
    }

    @Test
    fun numbersComeBack() {
        val random = Random(7)
        val points = List(500) { Point(random.nextInt() shr random.nextInt(31), random.nextInt() shr random.nextInt(31)) }
        val file = written { list("points", points) { lineItem { point(it).point(it, "~").length(it.x).number(it.y / 7.0) } } }
        var at = 0
        node(file).entries { _, node ->
            node.items {
                val line = it.line()
                val point = points[at++]
                assertTrue(line.isAtNumber)
                assertEquals(point, line.point())
                assertTrue(line.skipMark('~'))
                assertEquals(point, line.point())
                assertEquals(point.x, line.length())
                assertEquals(point.y / 7.0, line.number())
                assertTrue(line.isAtEnd)
            }
        }
        assertEquals(points.size, at)
        assertEquals("turned 0", written { line("k") { word("turned").angle(Angle(-0.0)) } }.trim().removePrefix("k: "))
    }

    @Test
    fun formsThatOtherProgramsWriteAreRead() {
        val expected = mapOf("a" to listOf("1", "x y"), "b" to mapOf("c" to "d", "e" to ""), "f" to "g")
        assertEquals<Any>(expected, tree("a:\n- 1\n- x y\nb:\n  c: d\n  e:\nf: g\n"))
        assertEquals<Any>(
            expected,
            tree("\uFEFF---\r\n# a remark\r\na: [1, 'x y']   # more\r\n\r\nb:\r\n    \"c\": d # e\r\n    e:   \r\n'f':   \"g\"\r\n"),
        )
        assertEquals<Any>(
            mapOf("a" to "x\n  y\n", "b" to "z", "c" to "p\n\n"),
            tree("a: |\n    x\n      y\n\nb: |-\n  z\n\nc: |+\n  p\n\n"),
        )
        assertEquals<Any>(listOf(listOf("a", "b"), mapOf("c" to "d")), tree("- - a\n  - b\n-\n  c: d\n"))
        assertContentEquals(emptyList(), node("").texts())
        assertFalse(node("# nothing\n").hasEntries)
    }

    @Test
    fun faultsNameTheirLine() {
        assertEquals("'a' is here twice at line 3", faultOf("a: 1\nb: 2\na: 3\n"))
        assertEquals("Two versions of the file were not merged at line 2", faultOf("a: 1\n<<<<<<< HEAD\nb: 2\n=======\nb: 3\n>>>>>>> x\n"))
        assertEquals("A tab where only spaces can indent at line 2", faultOf("a:\n\tb: 1\n"))
        assertEquals("This line is indented wrongly at line 4", faultOf("a:\n    b: 1\n\n  c: 2\n"))
        assertEquals("This line is indented wrongly at line 3", faultOf("a:\n  -   b: 1\n    c: 2\n"))
        assertEquals("This goes on in another line at line 2", faultOf("a: b\n  c\n"))
        assertEquals("There is no key here at line 2", faultOf("a: b\nc\n"))
        assertEquals("The quote is not closed in this line at line 1", faultOf("a: 'b\n"))
        assertEquals("There is more after the quote at line 1", faultOf("a: 'b' c\n"))
        assertEquals("A second document at line 2", faultOf("a: b\n---\nc: d\n"))
        for (kind in listOf("&x b", "*x", "!!str b", "> b", "{b: c}", "@b")) {
            assertEquals("A kind of YAML that these files do not use at line 2", faultOf("z: y\na: $kind\n"), kind)
        }
        assertEquals(
            "'c' is not understood here at line 1",
            assertFailsWith<YamlError> {
                node("1 c").line().run {
                    length()
                    finish()
                }
            }.message,
        )
    }
}
