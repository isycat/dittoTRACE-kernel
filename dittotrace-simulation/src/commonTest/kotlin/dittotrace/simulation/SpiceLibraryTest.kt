package dittotrace.simulation

import dittotrace.testkit.kicadFile
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SpiceLibraryTest {
    private val folder = "qa/data/eeschema/spice_netlists/libraries"

    @Test
    fun readsSubcircuits() {
        val library = read(kicadText("$folder/subckts.lib.spice"))
        val found =
            library.names.joinToString("\n") { name ->
                val model = assertNotNull(library.find(name))
                assertEquals(ModelType.SUBCKT, model.type)
                val parameters = model.parameters.all.map { "${it.name}=${it.default}" }
                (listOf(name) + model.pins.map { it.name } + parameters).joinToString(" ")
            }
        val expected =
            """
            NO_PARAMS_0 1 2
            ONE_PARAM_1 1 2 PARAM1=1
            ONE_PARAM_SHORT_FORM_2 1 2 PARAM1=1.0
            two_params_3 1 2 param1=1.1e+1 param2=2.2e+2
            two_params_short_form_4 1 2 param1=1.1E+1 param2=2.2E+2
            NOTHING_5
            Numparam_inside_6 1 2
            """.trimIndent()
        assertEquals(expected, found)
    }

    @Test
    fun keepsCoupledLinesAsCode() {
        val library = read(kicadText("$folder/cpl_models.lib.spice"))
        val expected =
            mapOf(
                "PLINE_MIXED" to "R=1 0 1 L={L11} {L12} {L22} G=0 0 0 C={C11} {C12} {C22}",
                "PLINE_BRACE_FIRST" to "R={R11} 0 {R22} L=1e-9 {L12} 1e-9",
                "PLINE_BRACED" to "R={R11} {R12} {R22}",
                "PLINE_NUMERIC" to "R=1 0 1 L=1e-9 0 1e-9",
                "PLINE_EMPTY" to "PLINE_EMPTY CPL",
            )
        assertEquals(expected.keys.toList(), library.names)
        for ((name, code) in expected) {
            val model = assertNotNull(library.find(name))
            assertEquals(ModelType.RAWSPICE, model.type)
            assertTrue(code in model.code, name)
        }
    }

    @Test
    fun findsNothingInBinaryFile() = assertEquals(emptyList(), read(kicadFile("$folder/invalid_binary.lib.spice").decodeToString()).names)

    @Test
    fun takesUnknownParametersAsCode() {
        val model = assertNotNull(read(".model D1 D(is=1n odd=3)\n").find("d1"))
        assertEquals(ModelShape.FALLBACK, model.shape)
        assertEquals(".model D1 D(is=1n odd=3)\n", model.code)
    }

    @Test
    fun passesOverComments() {
        val library = read(
            "; first\n* second\n// third\n.model A D ; is=2\n$ fourth\n* fifth\n.model B D(is=1n ; one\n* between\n+ n=2)\n",
        )
        assertEquals(listOf("A", "B"), library.names)
        assertEquals("2", library.find("B")?.value("n"))
    }

    @Test
    fun readsLevelInAnyCase() = assertEquals(ModelType.NMOS_BSIM3, read(".MODEL M1 NMOS (LEVEL=8 VTH0=0.5)\n").find("M1")?.type)

    @Test
    fun changesParentModel() {
        val library = read(".model B ako:A NPN(bf=200)\n.model A NPN(bf=100 is=1f)\n.model C ako:C NPN\n.model D ako:none NPN\n")
        val changed = assertNotNull(library.find("B"))
        assertEquals(listOf(ModelType.NPN_GUMMELPOON, "200", "1000a"), listOf(changed.type, changed.value("bf"), changed.value("is")))
        assertEquals(ModelShape.FALLBACK, library.find("C")?.shape)
        assertEquals(ModelShape.FALLBACK, library.find("D")?.shape)
    }

    @Test
    fun readsIncludedFiles() {
        val texts = mapOf("a" to ".include \"b\"\n.model A D\n", "b" to ".inc 'a'\n.lib x\n.model B D\n.include c\n")
        val files = LibraryFiles { path, _ -> texts[path]?.let { LibraryFile(path, it) } }
        val library = SpiceLibrary.read(assertNotNull(files.find("a", null)), files)
        assertEquals(listOf("B", "A"), library.names)
        assertEquals(listOf("Simulation model library not found at 'c'"), library.problems)
    }

    @Test
    fun tellsWhereSubcircuitHasNoEnd() {
        val library = read("\n.subckt A 1 2\nR1 1 2 1k\n")
        assertEquals(listOf("test:4: expected an .ends line"), library.problems)
    }

    private fun read(text: String) = SpiceLibrary.read(LibraryFile("test", text)) { _, _ -> null }
}
