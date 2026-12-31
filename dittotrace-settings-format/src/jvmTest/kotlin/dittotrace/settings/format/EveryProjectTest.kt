package dittotrace.settings.format

import dittotrace.board.project.ruleSettings
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleFile
import dittotrace.files.Json
import dittotrace.files.netClasses
import dittotrace.model.LayerSet
import dittotrace.nets.NetClasses
import dittotrace.schematic.checks.Check
import dittotrace.schematic.files.checkSettings
import dittotrace.schematic.files.schematicProject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Brings the settings and rules of all of KiCad's projects into our format and back. */
class EveryProjectTest {
    private val root = File("../build/kicad")

    private fun files(extension: String) = root.walk().filter { it.extension == extension }.sortedBy { it.path }

    /** The project file, or null for the few that are no JSON on purpose. */
    private fun project(file: File) = runCatching { Json.parse(file.readText()) as? Json.Object }.getOrNull()

    /** What the kernel takes from a project file, by what it is. */
    private fun taken(json: Json.Object): Map<String, Any?> {
        val nets = (json["net_settings"] as? Json.Object)?.let(::netClasses) ?: NetClasses()
        return mapOf(
            "rules" to ruleSettings(json).copy(exclusions = emptyList(), severities = emptyMap()),
            "severities" to BoardCheck.entries.map { it.key + " " + ruleSettings(json).severity(it) },
            "default class" to nets.default,
            "classes" to nets.classes,
            "labels" to nets.labels,
            "patterns" to nets.patterns,
            "colors" to nets.netColors,
            "chains" to nets.chainClasses + nets.chainNetClasses,
            "schematic" to schematicProject("a.kicad_pro", json).settings.copy(netClasses = NetClasses()),
            "checks" to checkSettings(json).copy(exclusions = emptyList(), severities = emptyMap()),
            "check severities" to Check.entries.map { it.key + " " + checkSettings(json).severityOf(it) },
            "component classes" to json.members("component_class_settings").filterKeys { it != "meta" }
                .filterValues { (it as? Json.Object)?.get("enabled") != Json.Flag(false) }
                .let { (Json.Object(it).without(null) as Json).takeIf { !it.isNothing } },
        )
    }

    @Test
    fun nothingThatTheKernelTakesIsLost() {
        val wrong = files("kicad_pro").mapNotNull { file ->
            val json = project(file) ?: return@mapNotNull null
            val own = boardSettings(written(BoardSettings(json.ownOfBoard()))).settings
            val shared = projectSettings(writtenOfProject(json.sharedByBoards()))
            val before = taken(json)
            val after = taken(shared.withOwn(own))
            val lost = before.keys.filter { before[it] != after[it] }
            if (lost.isEmpty()) null else file.path + lost.joinToString("") { "\n  $it\n  -${before[it]}\n  +${after[it]}" }
        }
        assertEquals("", wrong.joinToString("\n\n"))
    }

    @Test
    fun savingAgainChangesNoByte() {
        for (file in files("kicad_pro")) {
            val json = project(file) ?: continue
            val own = written(BoardSettings(json.ownOfBoard()))
            assertEquals(own, written(boardSettings(own)), file.path)
            val shared = writtenOfProject(json.sharedByBoards())
            assertEquals(shared, writtenOfProject(projectSettings(shared)), file.path)
        }
    }

    private fun rules(text: String) = RuleFile.read(text) { LayerSet.ALL_COPPER }

    @Test
    fun rulesStayTheSame() {
        for (file in files("kicad_dru")) {
            val text = file.readText()
            val before = rules(text)
            val lines = written(BoardSettings(rules = text))
            val back = boardSettings(lines).rules.orEmpty()
            if (OWN_WORDS + ":" in lines) {
                assertTrue(before.faults.isNotEmpty(), "${file.path} has rules without words for them")
                assertEquals(text.replace("\r\n", "\n"), back)
                continue
            }
            val after = rules(back)
            if (before.rules.isNotEmpty()) {
                assertEquals(
                    before.faults.isEmpty(),
                    after.faults.isEmpty(),
                    "${file.path} ${before.faults} ${after.faults}",
                )
            }
            fun said(file: RuleFile) = file.rules.map { rule ->
                val limits = rule.constraints.sortedBy { it.kind }.map { it.copy(assertion = null) to it.assertion?.text }
                listOf(rule.name, rule.condition?.text, rule.layerText, rule.severity, limits)
            }
            assertEquals(said(before).joinToString("\n"), said(after).joinToString("\n"), file.path)
            assertEquals(lines, written(BoardSettings(rules = back)), file.path)
        }
    }
}
