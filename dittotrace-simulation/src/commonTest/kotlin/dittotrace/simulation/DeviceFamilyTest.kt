package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceFamilyTest {
    @Test
    fun holdsEveryParameter() {
        val counts =
            """
            DIODE 76 30
            BJT 152 53
            VBIC 117 45
            HICUM2 149 61
            JFET 34 28
            JFET2 46 30
            MES 22 25
            MESA 71 30
            HFET1 68 28
            HFET2 40 28
            VDMOS 69 36
            MOS1 35 76
            MOS2 42 76
            MOS3 48 81
            BSIM1 81 14
            BSIM2 137 14
            MOS6 42 78
            BSIM3 429 46
            MOS9 48 81
            B4SOI 915 74
            BSIM4 892 84
            B3SOIFD 393 27
            B3SOIDD 393 27
            B3SOIPD 470 36
            HISIM2 486 59
            HISIMHV1 610 72
            HISIMHV2 730 74
            """.trimIndent()
        assertEquals(counts, DeviceFamily.entries.joinToString("\n") { "$it ${it.modelParameters.size} ${it.itemParameters.size}" })
    }

    @Test
    fun givesEachParameterAName() {
        for (family in DeviceFamily.entries) {
            val items = family.itemParameters
            val itemNames = items.map { it.name }.toSet()
            for ((name, same) in family.modelParameters.groupBy { it.name }) {
                assertEquals(1, same.map { it.id }.distinct().size, "$family $name")
                assertTrue(name !in itemNames, "$family $name")
                if (name.endsWith("_")) assertTrue(name.dropLast(1) in itemNames, "$family $name")
            }
            for ((name, same) in items.filter { !it.isOnlyRead }.groupBy { it.name }) {
                assertEquals(1, same.map { it.id }.distinct().size, "$family $name")
            }
        }
    }

    @Test
    fun knowsDefaultsOfFirstHeterostructureTransistor() =
        checkDefaults(DeviceFamily.HFET1, "l=1e-06 w=2e-05 m=1 dtemp=0 off= icvds= icvgs= temp=")

    @Test
    fun knowsDefaultsOfFieldEffectTransistors() {
        checkDefaults(DeviceFamily.HFET2, "l=1e-06 w=2e-05 m=1 dtemp=0 icvds= temp=")
        checkDefaults(DeviceFamily.MES, "area=1 m=1 icvds=")
        checkDefaults(DeviceFamily.MESA, "l=1e-06 w=2e-05 m=1 dtemp=0 td= ts=")
        checkDefaults(DeviceFamily.JFET, "area=1 m=1 dtemp=0 temp=")
        checkDefaults(DeviceFamily.JFET2, "area=1 m=1 dtemp=0 temp=")
        assertEquals(8, DeviceFamily.MES.itemParameters.first { it.name == "m" }.id)
    }

    private fun checkDefaults(family: DeviceFamily, expected: String) {
        val names = expected.split(' ').map { it.substringBefore('=') }
        val found = names.map { name -> "$name=${family.itemParameters.first { it.name == name }.default}" }
        assertEquals(expected, found.joinToString(" "))
    }
}
