package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ModelReaderTest {
    private val problems = mutableListOf<String>()

    @Test
    fun writesWhatItReads() {
        val fields =
            mapOf(
                ModelField.DEVICE to "NPN",
                ModelField.TYPE to "GUMMELPOON",
                ModelField.PINS to "1=C 2=B 3=E",
                ModelField.PARAMETERS to "bf=120 is=\"{a b}\"",
            )
        val model = modelFrom(fields, listOf("1", "2", "3"), allowsRaw = false, problems)
        val written = model.toFields()
        assertEquals(fields - ModelField.PARAMETERS, written.filterKeys { it in fields } - ModelField.PARAMETERS)
        assertEquals("is=\"{a b}\" bf=120", written[ModelField.PARAMETERS])
        assertEquals(emptyList(), problems)
    }

    @Test
    fun takesWhatItCannotReadAsCode() {
        val fields = mapOf(ModelField.DEVICE to "R", ModelField.PARAMETERS to "other=3", ModelField.PINS to "2=1 1=2")
        val model = modelFrom(fields, listOf("1", "2"), allowsRaw = true, problems)
        assertEquals(ModelType.RAWSPICE, model.type)
        assertEquals("R1 b a other=3\n", SpiceItem("R1", model, pinNumbers = listOf("1", "2"), pinNets = listOf("a", "b")).itemLines())
        modelFrom(fields, listOf("1", "2"), allowsRaw = false, problems)
        assertEquals(listOf("Unknown simulation model parameter 'other'"), problems)
    }

    @Test
    fun fillsValuesBeforeOneThatIsSet() {
        val model =
            modelFrom(
                mapOf(ModelField.DEVICE to "V", ModelField.TYPE to "SIN", ModelField.PARAMETERS to "f=60"),
                listOf("1", "2"),
                false,
                problems,
            )
        assertEquals(
            "V1 a b DC 0 SIN( 0 0 60 ) \n",
            SpiceItem("V1", model, pinNumbers = listOf("1", "2"), pinNets = listOf("a", "b")).itemLines(),
        )
    }

    @Test
    fun includesLibraryOfRawModel() {
        assertEquals("", modelFrom(mapOf(ModelField.DEVICE to "SPICE"), emptyList(), false, problems).rawLibrary)
        val fields = mapOf(ModelField.DEVICE to "SPICE", ModelField.PARAMETERS to "lib=device.lib")
        assertEquals("device.lib", modelFrom(fields, emptyList(), false, problems).rawLibrary)
    }

    @Test
    fun writesOnlyWhatPartChanges() {
        val library = ".model Q NPN(bf=100)\n.subckt S a b\n.ends\n"
        val libraries = ModelLibraries { path, _ -> LibraryFile(path, library) }
        val fields = mapOf(ModelField.LIBRARY to "x", ModelField.NAME to "Q")
        val same = libraries.model(fields + (ModelField.PARAMETERS to "bf=100"), listOf("1", "2", "3"), true, problems)
        assertEquals("Q", SpiceItem("Q1", same.model, same.name).ownModelName)
        val changed = libraries.model(fields + (ModelField.PARAMETERS to "bf=150"), listOf("1", "2", "3"), true, problems)
        val item = SpiceItem("Q1", changed.model, changed.name, "Q1.Q", listOf("1", "2", "3"), listOf("c", "b", "e"))
        assertEquals("Q1.Q", item.ownModelName)
        assertEquals(".model Q1.Q NPN\n+           bf=150\n", item.modelLines())
        assertEquals("Q1 c b e Q1.Q\n", item.itemLines())
        assertNotNull(libraries.libraries.single())
        assertEquals(emptyList(), problems)
    }
}
