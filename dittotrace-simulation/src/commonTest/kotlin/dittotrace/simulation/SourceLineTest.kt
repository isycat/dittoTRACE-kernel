package dittotrace.simulation

import kotlin.test.Test
import kotlin.test.assertEquals

class SourceLineTest {
    @Test
    fun writesPlainPoints() = check("0 0 1 1 2 0", "0 0 1 1 2 0")

    @Test
    fun keepsMicroPrefix() = check("0 0 1u 0 2u 1", "0 0 1u 0 2u 1")

    @Test
    fun keepsMilliPrefix() = check("0 0 1m 1 2m 0", "0 0 1m 1 2m 0")

    @Test
    fun writesMegaAsSpiceDoes() = check("0 0 1Meg 1", "0 0 1M 1")

    @Test
    fun keepsParameterNames() = check("0 0 {t_start} 1", "0 0 {t_start} 1")

    @Test
    fun mixesNamesAndPrefixes() = check("0 0 {t_rise} 1u {t_fall} 0", "0 0 {t_rise} 1u {t_fall} 0")

    @Test
    fun writesCurrentPoints() = check("0 0 1u 500m {t_end} 1", "0 0 1u 500m {t_end} 1", ModelType.I_PWL)

    @Test
    fun keepsSpacesInExpression() = check("0 0 {t_start + 1u} 1", "0 0 {t_start + 1u} 1")

    @Test
    fun keepsBracesInBraces() = check("0 0 {max( {t_a}, {t_b} )} 1", "0 0 {max( {t_a}, {t_b} )} 1")

    @Test
    fun writesMegaInExpression() = check("0 0 {t_start + 1Meg} 1", "0 0 {t_start + 1M} 1")

    @Test
    fun keepsNamesAndOperatorsInExpression() = check("0 0 {t_start + 1u * scale} 1", "0 0 {t_start + 1u * scale} 1")

    @Test
    fun keepsSpiceNotationInExpression() = check("0 0 {1Meg + t_start} 1", "0 0 {1Meg + t_start} 1")

    private fun check(expected: String, points: String, type: ModelType = ModelType.V_PWL) {
        val model = Model(type).apply { setValue("pwl", points) }
        val item = SpiceItem("1", model, pinNets = listOf("a", "b"))
        assertEquals("PWL( $expected )", sourceValue(model).trim())
        assertEquals("${type.item}1 PWL( $expected ) \n", item.itemLines())
    }
}
