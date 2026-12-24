package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InferredModelTest {
    @Test
    fun readsValuesOfPassiveParts() {
        val cases =
            listOf(
                Triple("C1", "33M", "c=33M"),
                Triple("C2", "33m", "c=33m"),
                Triple("C3", "33Meg", "c=33M"),
                Triple("C4", "33,000uF", "c=33000u"),
                Triple("C5", "3,300uF", "c=3300u"),
                Triple("C6", "33000uF", "c=33000u"),
                Triple("C7", "3300uF", "c=3300u"),
                Triple("C8", "3.3uF", "c=3.3u"),
                Triple("C9", "3,3uF", "c=3.3u"),
                Triple("C10", "3,32uF", "c=3.32u"),
                Triple("C11", "3u3", "c=3.3u"),
                Triple("C12", "3p3", "c=3.3p"),
                Triple("C13", "3u32", "c=3.32u"),
                Triple("R1", "3R3", "r=3.3"),
                Triple("R2", "3K3", "r=3.3K"),
                Triple("R3", "3K32", "r=3.32K"),
                Triple("R4", "3,000.5", "r=3000.5"),
                Triple("R5", "3.000,5", "r=3000.5"),
                Triple("R6", "3000.5", "r=3000.5"),
                Triple("R7", "3,000K", "r=3000K"),
                Triple("R8", "3.000K", "r=3.000K"),
                Triple("R9", "3.0,000,000", ""),
                Triple("X1", "3.3K", ""),
                Triple("C14", "33,000,000uF", "c=33000000u"),
                Triple("C15", "33 000 000uF", "c=33000000u"),
                Triple("C16", "33.000,000uF", "c=33000.000u"),
                Triple("C17", "3.3 µF", "c=3.3u"),
                Triple("R10", "R1*2", "r=R1*2"),
            )
        for ((reference, value, expected) in cases) {
            val fields = infer(reference, ModelField.VALUE to value)
            assertEquals(expected, fields?.text(ModelField.PARAMETERS).orEmpty().replace("\"", ""), "$reference $value")
        }
        assertEquals("=", infer("R10", ModelField.VALUE to "R1*2")?.get(ModelField.TYPE))
    }

    @Test
    fun joinsPinsInOrder() = assertEquals("1=+ 2=-", infer("R1", ModelField.VALUE to "10k")?.get(ModelField.PINS))

    @Test
    fun readsValuesOfSources() {
        val direct = infer("V1", ModelField.VALUE to "DC 5V")
        assertEquals(
            listOf("V", "DC", "dc=\"5\" "),
            listOf(ModelField.DEVICE, ModelField.TYPE, ModelField.PARAMETERS).map {
                direct?.get(it)
            },
        )
        assertEquals("ac=\"1.5m\" ", infer("I1", ModelField.VALUE to "AC 1.5mA")?.get(ModelField.PARAMETERS))
    }

    @Test
    fun leavesPartsWithModelsAlone() {
        assertNull(infer("R1", ModelField.VALUE to "10k", ModelField.DEVICE to "SPICE"))
        assertNull(infer("R1", ModelField.VALUE to "10k", ModelField.LIBRARY to "a.lib"))
        assertNull(infer("U1", ModelField.VALUE to "10k"))
    }

    private fun infer(reference: String, vararg fields: Pair<String, String>): ModelFields? =
        inferredFields(ModelInput(reference.trimEnd { it in '0'..'9' }, mapOf(*fields), listOf("1", "2"), listOf("1", "2")))

    @Test
    fun changesValueOnlyWhereModelIsInIt() {
        val libraries = ModelLibraries { _, _ -> null }
        val input = ModelInput("R", mapOf(ModelField.VALUE to "3R3"), listOf("1", "2"), listOf("1", "2"))
        val model = libraries.model(input, allowsRaw = false, mutableListOf()).model
        assertEquals("3.3", model.toFields()[ModelField.VALUE])
        val apart = libraries.model(
            model.toFields() - ModelField.VALUE + (ModelField.PARAMETERS to "r=3.3"),
            listOf("1", "2"),
            false,
            mutableListOf(),
        )
        assertEquals(null, apart.model.toFields()[ModelField.VALUE])
    }
}
