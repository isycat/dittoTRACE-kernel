package dittotrace.expressions

import dittotrace.expressions.VariableUse.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Ported from KiCad's test_text_var_dependency.cpp. */
class VariableUseTest {
    private fun usesOf(vararg tokens: String) = tokens.map(VariableUse::of)

    private fun assertUses(text: String, vararg uses: VariableUse) = assertEquals(uses.toList(), VariableUse.allIn(text))

    @Test
    fun keyFromToken() {
        val expected = mapOf(
            "VALUE" to VariableUse(Kind.LOCAL, "VALUE"),
            "U1:VALUE" to VariableUse(Kind.OTHER_ITEM, "U1"),
            ":VALUE" to VariableUse(Kind.LOCAL, ":VALUE"),
            "U1:" to VariableUse(Kind.LOCAL, "U1:"),
            "PROJECTNAME" to VariableUse(Kind.TITLE_BLOCK, "PROJECTNAME"),
            "REVISION" to VariableUse(Kind.TITLE_BLOCK, "REVISION"),
            "COMMENT9" to VariableUse(Kind.TITLE_BLOCK, "COMMENT9"),
            "SHEETNAME" to VariableUse(Kind.PLACE, "SHEETNAME"),
            "OP" to VariableUse(Kind.OPERATING_POINT, "OP"),
            "OP:1" to VariableUse(Kind.OPERATING_POINT, "OP", "1"),
        )
        for ((token, use) in expected) assertEquals(use, VariableUse.of(token))
    }

    @Test
    fun keyEquality() {
        assertEquals(VariableUse.of("U1:VALUE"), VariableUse.of("U1:MPN"))
        assertNotEquals(VariableUse.of("U1:VALUE"), VariableUse.of("U2:VALUE"))
    }

    @Test
    fun extract() {
        assertUses("plain text, nothing to see")
        assertUses($$"${VALUE}", VariableUse(Kind.LOCAL, "VALUE"))
        assertUses($$"${U1:VALUE}", VariableUse(Kind.OTHER_ITEM, "U1"))
        assertUses(
            $$"R=${R12:VALUE}, C=${C3:VALUE}, sheet=${SHEETNAME}",
            VariableUse(Kind.OTHER_ITEM, "R12"),
            VariableUse(Kind.OTHER_ITEM, "C3"),
            VariableUse(Kind.PLACE, "SHEETNAME"),
        )
        assertUses($$"literal \\${VALUE} here")
        assertUses($$"${ERC_WARNING something}", VariableUse(Kind.LOCAL, "ERC_WARNING something"))
    }

    @Test
    fun extractNestedReferences() {
        assertUses($$"${FOO${BAR}", VariableUse(Kind.LOCAL, "BAR"), VariableUse(Kind.LOCAL, $$"FOO${BAR}"))
        assertUses($$"${FOO_${BAR}}", VariableUse(Kind.LOCAL, "BAR"), VariableUse(Kind.LOCAL, $$"FOO_${BAR}"))
        assertUses($$"${U1:NET_NAME(@{${ROW}-2})}", VariableUse(Kind.LOCAL, "ROW"), VariableUse(Kind.OTHER_ITEM, "U1"))
        assertUses($$"@{2*${X}}", VariableUse(Kind.LOCAL, "X"))
    }

    @Test
    fun usersAreFoundByWhatTheyUse() {
        val (value, sheet) = usesOf("R1:VALUE", "SHEETNAME")
        val users = VariableUsers<String>()
        users.set("a", listOf(value))
        users.set("b", listOf(value, sheet))
        users.set("c", listOf(sheet))
        assertEquals(setOf("a", "b"), users.of(value))
        assertEquals(setOf("b", "c"), users.of(sheet))
        assertEquals(3, users.itemCount)
        users.set("a", emptyList())
        users.set("a", emptyList())
        assertEquals(setOf("b"), users.of(value))
        assertEquals(2, users.itemCount)
    }

    @Test
    fun settingAgainReplaces() {
        val (old, new) = usesOf("U1:VALUE", "U2:MPN")
        val users = VariableUsers<String>()
        users.set("a", listOf(old))
        users.set("a", listOf(new))
        assertEquals(emptySet(), users.of(old))
        assertEquals(setOf("a"), users.of(new))
        assertEquals(1, users.itemCount)
    }

    @Test
    fun usersAreFoundByKind() {
        val users = VariableUsers<String>()
        users.set("title", usesOf("REVISION"))
        users.set("other", usesOf("U1:VALUE"))
        users.set("local", usesOf("VALUE"))
        assertEquals(setOf("title"), users.of(setOf(Kind.TITLE_BLOCK, Kind.PLACE)))
        assertEquals(setOf("other", "local"), users.of(setOf(Kind.OTHER_ITEM, Kind.LOCAL)))
    }

    @Test
    fun operatingPointsAreNotTracked() {
        val users = VariableUsers<String>()
        users.set("a", usesOf("OP:1", "OP"))
        assertEquals(0, users.itemCount)
    }
}
