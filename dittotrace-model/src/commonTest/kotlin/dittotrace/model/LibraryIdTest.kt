package dittotrace.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryIdTest {
    @Test
    fun parseFullyQualified() {
        val id = assertNotNullId("Package_SO:DGG56")
        assertEquals("Package_SO" to "DGG56", id.library to id.name)
        assertTrue(id.isComplete && !id.isLegacy && !id.isEmpty)
    }

    private fun assertNotNullId(text: String) = LibraryId.parse(text) ?: error("$text is an id")

    @Test
    fun parseLegacy() {
        val id = assertNotNullId("DGG56")
        assertEquals("" to "DGG56", id.library to id.name)
        assertTrue(!id.isComplete && id.isLegacy && !id.isEmpty)
    }

    @Test
    fun equalityFullyQualified() {
        assertEquals(LibraryId("Package_SO", "DGG56"), assertNotNullId("Package_SO:DGG56"))
        assertNotEquals(LibraryId("Package_SO", "DGG56"), LibraryId("OtherLib", "DGG56"))
        assertNotEquals(LibraryId("Package_SO", "DGG56"), assertNotNullId("DGG56"))
    }

    @Test
    fun formatRoundTrip() {
        for (text in listOf("Package_SO:DGG56", "DGG56")) assertEquals(text, "${LibraryId.parse(text)}")
    }

    @Test
    fun emptyId() {
        assertTrue(LibraryId.NONE.isEmpty)
        assertFalse(LibraryId.NONE.isComplete || LibraryId.NONE.isLegacy)
    }

    @Test
    fun sharedForbiddenListDrivesLibIdValidation() {
        assertEquals("<>\"\\:\t\n\r", LibraryId.FORBIDDEN)
        assertEquals("<>\"\\:\t\n\r%$/?|*", LibraryId.FORBIDDEN_IN_FILES)
        for (c in LibraryId.FORBIDDEN) assertEquals(3, LibraryId.firstForbidden("abc$c"))
        assertNull(LibraryId.parse("lib:a<b"))
    }

    @Test
    fun filenameRulesSupersetOfLibId() {
        assertTrue(LibraryId.FORBIDDEN.all { it in LibraryId.FORBIDDEN_IN_FILES })
        for (c in "%$/") assertEquals(-1, LibraryId.firstForbidden("abc$c"))
        assertEquals("a_b_c", LibraryId.repaired("a/b:c"))
    }
}
