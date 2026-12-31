package dittotrace.board.rules

import dittotrace.nets.EqualLengths
import dittotrace.nets.EqualLengths.Limit
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What net classes ask of lengths, in rule files of KiCad. */
class EqualLengthRulesTest {
    private val nets = listOf("Q0", "Q1", "P")

    private fun classes(equal: EqualLengths = EqualLengths.NONE, vararg others: NetPattern) = NetClasses(
        classes = listOf(NetClass("QSPI", 1, equalLengths = equal), NetClass("Power", 0)).associateBy { it.name },
        patterns = listOf(NetPattern("Q*", "QSPI"), NetPattern("P", "Power")) + others,
    )

    private fun equal(within: Int?, inPairs: Int? = null) = EqualLengths(
        within?.let { EqualLengths.NONE.all.copy(length = it, isOn = true) } ?: EqualLengths.NONE.all,
        inPairs?.let { EqualLengths.NONE.inPairs.copy(length = it, isOn = true) } ?: EqualLengths.NONE.inPairs,
        followsChains = false,
    )

    @Test
    fun aClassIsARuleForItsNets() {
        val rules = EqualLengthRules(classes(equal(500_000)), nets)
        val own = "(rule \"wide\"\n\t(constraint track_width (min 1mm)))"
        val text = assertNotNull(rules.addedTo("(version 1)\n\n$own\n"))
        val rule = "(rule \"QSPI, equal lengths\"\n\t(condition \"A.hasNetclass('QSPI')\")\n\t(constraint skew (max 0.5mm)))"
        assertEquals("(version 1)\n\n$rule\n\n$own\n", text)
        assertEquals("(version 1)\n\n$rule\n", rules.addedTo(null))
        assertNull(EqualLengthRules(classes(), nets).addedTo(null))
        assertEquals(own, EqualLengthRules(classes(), nets).addedTo(own))
    }

    @Test
    fun whatWasWrittenIsRead() {
        val timed = EqualLengths(Limit(500_000, 2_500_000, true), Limit(100_000, 400_000, true), isInTime = true, followsChains = false)
        for (equal in listOf(equal(500_000), equal(null, 100_000), equal(250_000, 50_000), timed)) {
            val all = classes(equal)
            val rules = EqualLengthRules(all, nets)
            val text = assertNotNull(rules.addedTo("(version 1)\n(rule a (constraint clearance (min 1mm)))\n"))
            val read = RuleFile.read(text) { error("no layers") }
            assertTrue(read.faults.isEmpty(), read.faults.toString())
            // The rules of a class that says so already only go.
            val again = assertNotNull(rules.foundIn(text))
            assertEquals(all, again.classes)
            assertEquals("(version 1)\n\n(rule a (constraint clearance (min 1mm)))\n", again.text)
        }
        val text = assertNotNull(EqualLengthRules(classes(equal(500_000)), nets).addedTo(null))
        assertEquals(classes(equal(500_000)), assertNotNull(EqualLengthRules(classes(), nets).foundIn(text)).classes)
    }

    @Test
    fun aRuleForOneClassAloneIsItsSetting() {
        fun found(rule: String) = EqualLengthRules(classes(), nets).foundIn("(version 1)\n$rule\n")
        val skew = "(constraint skew (max 0.2mm))"
        val expected = classes(equal(200_000))
        for (condition in listOf("A.hasNetclass('QSPI')", "A.NetClass == 'QSPI'")) {
            val read = assertNotNull(found("(rule x $skew (condition \"$condition\"))"))
            assertEquals(expected, read.classes)
            assertEquals("(version 1)\n", read.text)
        }
        val asks = "(condition \"A.hasNetclass('QSPI')\")"
        for (other in listOf(
            "(rule x $skew)",
            "(rule x $skew (condition \"A.hasNetclass('QSPI') && A.Layer == 'F.Cu'\"))",
            "(rule x $skew (condition \"A.hasNetclass('Q*')\"))",
            "(rule x $skew (condition \"A.hasNetclass('None')\"))",
            "(rule x (constraint skew (min 0.1mm) (max 0.2mm)) $asks)",
            "(rule x (constraint length (max 0.2mm)) $asks)",
            "(rule x $skew (severity warning) $asks)",
            // This one wins over the first, which it could not over a setting.
            "(rule all $skew) (rule x $skew $asks)",
        )) {
            assertNull(found(other), other)
        }
    }

    @Test
    fun netsThatGoByAnotherClassAreLeftOut() {
        val both = classes(equal(500_000), NetPattern("Q1", "Power"))
        val rules = EqualLengthRules(both, nets)
        val text = assertNotNull(rules.addedTo(null))
        assertTrue("A.hasNetclass('QSPI') && !A.hasNetclass('Power')" in text)
        assertEquals("(version 1)\n", assertNotNull(rules.foundIn(text)).text)
        val plain = text.replace(" && !A.hasNetclass('Power')", "")
        assertNull(rules.foundIn(plain))
        assertFalse("Power" in plain)
    }
}
