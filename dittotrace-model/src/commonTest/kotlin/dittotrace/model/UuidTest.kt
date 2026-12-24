package dittotrace.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val STAMP = 0xAABBCCDD.toInt()

private fun small(value: Long) = Uuid(0, value)

class UuidTest {
    @Test
    fun seeding() {
        val first = Random(0).let { random -> List(4) { Uuid.random(random) } }
        val second = Random(0).let { random -> List(4) { Uuid.random(random) } }
        assertEquals(4, first.toSet().size)
        assertEquals(first, second)
        assertTrue(first.all { it.toString()[14] == '4' && it.toString()[19] in "89ab" })
    }

    @Test
    fun kiidPathTest() {
        val steps = List(4) { Uuid.random() }
        assertTrue(UuidPath(steps).endsWith(UuidPath(steps.drop(1))))
        assertFalse(UuidPath(steps.drop(1)).endsWith(UuidPath(steps)))
        assertEquals(UuidPath(steps), UuidPath.parse(UuidPath(steps).toString()))
    }

    @Test
    fun legacyTimestamp() {
        assertEquals(STAMP, Uuid.ofTimestamp(STAMP).timestamp)
        assertEquals("AABBCCDD", Uuid.ofTimestamp(STAMP).timestampText())
        assertEquals("00000012", Uuid.ofTimestamp(0x12).timestampText())
        assertEquals(Uuid.ofTimestamp(STAMP), Uuid.parse("AABBCCDD"))
        assertEquals(Uuid.ofTimestamp(0x12), Uuid.parse("00000012"))
        assertTrue(Uuid.ofTimestamp(STAMP).isTimestamp)
        assertFalse(Uuid.random().isTimestamp)
    }

    @Test
    fun byteRoundTrip() {
        val text = "01234567-89ab-cdef-0123-456789abcdef"
        assertEquals(text, Uuid.parse(text).toString())
        assertEquals(Uuid.parse(text), Uuid.parse(text.uppercase().replace("-", "")))
        for (bad in listOf("", "0123456789", "g1234567-89ab-cdef-0123-456789abcdef", "+1", "$text-")) assertNull(Uuid.parse(bad), bad)
    }

    @Test
    fun combineDeterministic() {
        val (a, b, c) = List(3) { Uuid.random() }
        assertEquals(a xor b, b xor a)
        assertNotEquals(a xor b, a xor c)
        assertFalse(a xor b in setOf(a, b))
    }

    @Test
    fun combineWithKnownValues() {
        assertEquals("00000000-0000-0000-0000-000000000003", "${small(1) xor small(2)}")
        assertEquals(Uuid.NIL, small(1) xor small(1))
    }

    @Test
    fun combineUniqueness() {
        val ids = List(10) { Uuid.random() }
        assertEquals(45, ids.flatMapIndexed { i, a -> ids.drop(i + 1).map { a xor it } }.toSet().size)
    }

    @Test
    fun fromDeterministicStringPinnedOutput() {
        assertEquals("d645496c-72ea-dfdb-92c1-78b59d2354ae", "${Uuid.ofName("Device:R")}")
        assertEquals("b9495ba4-dc44-bfa3-d088-a4eb656b1fb2", "${Uuid.ofName("R_0402_1005Metric")}")
        assertEquals("6cfc0645-11f5-e66f-a194-2648b4eaec33", "${Uuid.ofName("some known string")}")
        assertNotEquals(Uuid.ofName("Device:R"), Uuid.ofName("Device:C"))
    }

    @Test
    fun makeRelativeToKeepsUncontainedPath() {
        val base = UuidPath(listOf(small(1), small(2)))
        assertNull(UuidPath(listOf(small(1))).relativeTo(base))
        assertEquals(UuidPath(listOf(small(3))), (base + small(3)).relativeTo(base))
    }

    @Test
    fun theNextIdCarries() {
        assertEquals(small(2), small(1).next())
        assertEquals(Uuid(1, 0), small(-1).next())
        assertTrue(small(-1) > small(1))
    }
}
