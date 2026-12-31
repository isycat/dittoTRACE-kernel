package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RepeatedModelTest {
    private val dual = listOf("3=+IN 2=-IN 1=OUT", "5=+IN 6=-IN 7=OUT", "4=VEE 8=VCC")
    private val opamp = subcircuit("+IN", "-IN", "VCC", "VEE", "OUT")

    @Test
    fun readsPinsInOrder() = assertEquals(listOf("3" to "+IN", "2" to "-IN", "1" to "OUT"), pins("3=+IN 2=-IN 1=OUT")?.pins)

    @Test
    fun joinsTwoPinsToOnePinOfModel() = assertEquals(2, pins("3=+IN 5=+IN")?.pins?.size)

    @Test
    fun readsRepeatedPinOnce() = assertEquals(listOf("3" to "+IN"), pins("3=+IN 3=+IN")?.pins)

    @Test
    fun refusesPinWithoutModelPin() = assertNull(pins("5="))

    @Test
    fun refusesPinWithoutNumber() = assertNull(pins("=OUT"))

    @Test
    fun refusesWordWithoutEqualsSign() = assertNull(pins("OUT"))

    @Test
    fun refusesPinJoinedTwice() = assertNull(pins("3=+IN 3=-IN"))

    @Test
    fun joinsEveryPinOfSymbol() {
        val model = assertNotNull(repeat())
        assertEquals((1..8).map { "$it" }, model.pins.map { it.number }.sorted())
        assertEquals(8, model.pins.map { it.name }.distinct().size)
    }

    @Test
    fun definesSubcircuitWithCopies() {
        val model = assertNotNull(repeat())
        val expected =
            """
            .subckt ${model.name} n3 n2 n1 n5 n6 n7 n8 n4
            X1 n3 n2 n8 n4 n1 uopamp_single
            X2 n5 n6 n8 n4 n7 uopamp_single
            .ends

            """.trimIndent()
        assertEquals(expected, SpiceItem("U1", model, model.name, model.name).modelLines())
    }

    @Test
    fun sharesNameBetweenEqualModels() {
        assertEquals(repeat()?.name, repeat(subcircuit("+IN", "-IN", "VCC", "VEE", "OUT"))?.name)
        assertNotEquals(repeat()?.name, repeat(name = "other_opamp")?.name)
    }

    @Test
    fun namesCurrents() {
        val names = SpiceItem("U1", assertNotNull(repeat())).currents()
        assertEquals(8, names.size)
        assertTrue(names.all { it.startsWith("I(XU1:") })
    }

    @Test
    fun refusesUnknownSharedPin() = assertNull(repeat(shared = listOf("VGG")))

    @Test
    fun refusesPinOfModelInNoUnit() = assertNull(repeat(units = listOf("3=+IN 2=-IN", "5=+IN 6=-IN", "4=VEE 8=VCC")))

    @Test
    fun refusesSharedPinInNoUnit() = assertNull(repeat(units = dual.dropLast(1) + "4=VEE"))

    @Test
    fun refusesSharedPinOnTwoNets() = assertNull(repeat(units = listOf(dual[0] + " 4=VCC", dual[1], "9=VEE 8=VCC")))

    @Test
    fun joinsSharedPinsOfFourCopies() {
        val units = listOf("1=A 2=B 3=Y", "4=A 5=B 6=Y", "9=A 10=B 8=Y", "12=A 13=B 11=Y", "14=VCC 7=GND")
        val model = assertNotNull(repeat(subcircuit("A", "B", "Y", "VCC", "GND"), "nand_single", units, listOf("VCC", "GND")))
        val copies = model.definition().lines().filter { it.endsWith(" nand_single") }.map { it.split(' ') }
        assertEquals(4, copies.size)
        for (copy in copies) assertEquals(listOf("n14", "n7"), copy.subList(4, 6))
    }

    @Test
    fun leavesMissingPinOfCopyOpen() {
        val model =
            assertNotNull(
                repeat(subcircuit("+IN", "-IN", "VCC", "VEE", "OUT", "EN"), units = listOf(dual[0] + " 9=EN", dual[1], dual[2])),
            )
        assertTrue(" nc_1_EN " in model.definition())
    }

    private fun pins(text: String) = UnitPins.parse(text, 1, "U1", mutableListOf())

    private fun repeat(
        base: Model = opamp,
        name: String = "uopamp_single",
        units: List<String> = dual,
        shared: List<String> = listOf("VCC", "VEE"),
    ): RepeatedModel? {
        val problems = mutableListOf<String>()
        val pins = units.mapIndexed { i, text -> assertNotNull(UnitPins.parse(text, i + 1, "U1", problems)) }
        return RepeatedModel.of(base, name, pins, shared, problems).also { assertEquals(if (it == null) 1 else 0, problems.size) }
    }

    private fun subcircuit(vararg pins: String) =
        Model(ModelType.SUBCKT).apply { pins.forEachIndexed { i, name -> addPin(ModelPin(name, "${i + 1}")) } }
}
