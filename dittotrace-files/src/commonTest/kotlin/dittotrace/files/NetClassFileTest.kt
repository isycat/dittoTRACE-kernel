package dittotrace.files

import dittotrace.nets.EqualLengths
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NetClassFileTest {
    private fun again(classes: NetClasses) = netClasses(Json.parse(classes.toJson().format()) as Json.Object)

    @Test
    fun netChainClassesJsonRoundTrip() {
        val chains = mapOf("CHAIN_A" to "Default", "CHAIN_WITH_SPACES and: punctuation!" to "Power", "Unicode_éèê" to "RF_µwave")
        val classes = NetClasses(chainClasses = chains, chainNetClasses = mapOf("CHAIN_A" to "Fast"))
        assertEquals(classes, again(classes))
        assertEquals(NetClasses(), again(NetClasses()))
    }

    @Test
    fun netChainClassesJsonDropsEmptyValues() {
        val json = Json.parse("""{"net_chain_classes": {"A": "", "B": "Power"}}""") as Json.Object
        assertEquals(mapOf("B" to "Power"), netClasses(json).chainClasses)
    }

    /** The settings of KiCad's own projects say the same after they are written again. */
    @Test
    fun projectsKeepTheirNetClasses() {
        for (name in listOf("eeschema/netlists/multinetclasses/multinetclasses", "pcbnew/component_classes_drc", "pcbnew/issue18142")) {
            val project = Json.parse(kicadText("qa/data/$name.kicad_pro")) as Json.Object
            val classes = netClasses(project["net_settings"] as Json.Object)
            assertEquals(classes, again(classes), name)
        }
    }

    @Test
    fun whatKicadHasNoPlaceForIsKept() {
        val equal = EqualLengths(EqualLengths.Limit(250_000, 1_500_000, isOn = true), isInTime = true, followsChains = false)
        val group = NetClass("USB", buriedViaDiameter = 450_000, buriedViaDrill = 200_000, narrowsAtPads = false, equalLengths = equal)
        val classes = NetClasses(classes = mapOf("USB" to group))
        assertEquals(classes, again(classes))
    }

    @Test
    fun oldFilesNameTheNetsOfAClass() {
        val entries = """{"name": "Default", "nets": ["A"]}, {"name": "P", "clearance": 0.3, "nets": ["~RST"]}"""
        val text = """{"classes": [$entries], "meta": {"version": 0}}"""
        val classes = netClasses(Json.parse(text) as Json.Object)
        assertEquals(listOf(NetPattern("A", "Default"), NetPattern("~{RST}", "P")), classes.patterns)
        assertEquals(NetClass("P", priority = 1, clearance = 300_000), classes.classes["P"])
    }

    @Test
    fun jsonIsReadAndWritten() {
        val text = "{\n  \"a\": [\n    1,\n    -2.50,\n    \"\\n\\u0001é\"\n  ],\n  \"b\": {},\n  \"c\": null,\n  \"d\": true\n}"
        assertEquals(text, Json.parse(text).format())
        assertEquals("[]", Json.parse(" // note\n[ /* none */ ]").format())
        for (wrong in listOf("", "{", "[1,]", "{\"a\" 1}", "01", "tru", "\"a", "[1] 2")) {
            assertFailsWith<SyntaxError>(wrong) {
                Json.parse(wrong)
            }
        }
        val json = Json.parse("""{"a": {"b.c": 1, "d": {"e": 2}}}""") as Json.Object
        assertEquals(listOf(1, 2, null), listOf("a.b.c", "a.d.e", "a.x").map { json.whole(it) })
        assertEquals(3, json.with("a.x.y", Json.of(3)).whole("a.x.y"))
    }
}
