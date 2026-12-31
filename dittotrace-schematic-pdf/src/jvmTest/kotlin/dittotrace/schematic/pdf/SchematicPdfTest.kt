package dittotrace.schematic.pdf

import dittotrace.drawing.Paper
import dittotrace.expressions.Surroundings
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchematicPdfTest {
    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private fun source(path: String, variant: String = ""): SchematicSource {
        val project = checkNotNull(loadSchematicProject("$path.kicad_sch") { runCatching { kicadFile(it) }.getOrNull() })
        return SchematicSource(project.schematic, StillWorld, variant)
    }

    private val programmer = source("demos/pic_programmer/pic_programmer")

    /** The file as text, each byte one character, with its streams unpacked. */
    private fun read(source: SchematicSource, options: SchematicPdfOptions = SchematicPdfOptions()): String {
        val file = assertNotNull(schematicPdf(source, options, "dittoTRACE 1", "2026-01-31T12:00:00Z"))
        return STREAM.replace(file.toString(Charsets.ISO_8859_1)) { match ->
            val out = ByteArrayOutputStream()
            InflaterOutputStream(out).use { it.write(match.groupValues[1].toByteArray(Charsets.ISO_8859_1)) }
            "stream\n" + out.toString(Charsets.ISO_8859_1) + "\nendstream"
        }
    }

    private fun count(what: String, file: String) = file.split(what).size - 1

    private fun colorsOf(file: String) =
        Regex("""^([\d.]+ [\d.]+ [\d.]+) RG""", RegexOption.MULTILINE).findAll(file).map { it.groupValues[1] }.toSet()

    @Test
    fun everySheetAtTheTopHasItsPage() {
        val several = source("qa/data/eeschema/issue25198/SVG-Test")
        assertEquals(3, several.schematic.tops.size)
        assertEquals(setOf("Toplevel1", "Toplevel2", "Toplevel3"), several.schematic.tops.map { it.name }.toSet())
        assertEquals(3, count("/Type /Page ", read(several)))
    }

    @Test
    fun pagesThatHadOneNumberHaveDifferentOnes() {
        val places = source("qa/data/eeschema/issue24760/issue24760").schematic.hierarchy.places
        assertEquals(11, places.size)
        assertEquals(11, places.map { it.page }.filter { it.isNotEmpty() }.toSet().size)
    }

    @Test
    fun everySheetHasItsPage() {
        val file = read(programmer)
        assertEquals(2, count("/Type /Page ", file))
        assertContains(file, "/Title (JDM - COM84 PIC Programmer with 13V DC/DC converter)")
        assertContains(file, "/Title (1: pic_programmer)")
        assertContains(file, "/Title (2: pic_sockets)")
        assertContains(file, "/Title (U4 \\(LT1373\\))")
        // The sheet leads to its page, and labels on that back up.
        assertTrue(count("/Subtype /Link", file) > 1)
    }

    @Test
    fun onlyTheWantedPagesAreInTheFile() {
        val file = read(programmer, SchematicPdfOptions(isWanted = { it == "2" }))
        assertEquals(1, count("/Type /Page ", file))
        assertFalse("(1: pic_programmer)" in file)
        assertContains(file, "(2: pic_sockets)")
        assertNull(schematicPdf(programmer, SchematicPdfOptions(isWanted = { false }), "", "2026-01-31T12:00:00Z"))
    }

    @Test
    fun withoutColorsEverythingIsBlack() {
        assertEquals(setOf("0 0 0"), colorsOf(read(programmer, SchematicPdfOptions(colors = null))))
        assertTrue(colorsOf(read(programmer)).size > 5)
    }

    @Test
    fun sheetsAreMadeToFitOtherPaper() {
        val file = read(programmer, SchematicPdfOptions(paper = Paper.Size.A5))
        assertContains(file, "/MediaBox [0 0 595.296 419.544]")
        assertContains(file, "0.000199")
    }

    @Test
    fun theScreenColorCoversThePaper() {
        val file = read(programmer, SchematicPdfOptions(hasPaperColor = true, drawingSheet = null))
        assertEquals(2, count("0.9608 0.9569 0.9373 rg\n0 0 m\n", file))
    }

    @Test
    fun whatIsNotFittedIsDrawnPaler() {
        val plain = read(source("qa/data/cli/variants/variants"))
        val variant = read(source("qa/data/cli/variants/variants", "Variant 1"))
        // Half of the red of symbols, without its hue.
        val pale = "0.6294 0.6294 0.6294 RG"
        assertTrue(count(pale, plain) != count(pale, variant), "both have ${count(pale, plain)}")
    }

    @Test
    fun marksOfSimulationsAreForTheScreenOnly() {
        // Six holes and a jumper of this design are left out of simulations.
        assertFalse("0.7608 0.7608 0.7608 RG" in read(programmer))
    }

    private companion object {
        val STREAM = Regex("(?<=/FlateDecode /Length \\d{1,9} >>\n)stream\n(.*?)\nendstream(?=\nendobj)", RegexOption.DOT_MATCHES_ALL)
    }
}
