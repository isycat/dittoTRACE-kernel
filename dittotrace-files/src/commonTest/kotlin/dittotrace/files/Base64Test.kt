package dittotrace.files

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class Base64Test {
    @Test
    fun theDigitsCanEndWithoutPadding() {
        val texts = mapOf(
            "" to "",
            "TWFu" to "Man",
            "TWE" to "Ma",
            "TQ" to "M",
            "TWE=" to "Ma",
            "TQ==" to "M",
            "aGVsbG8gd29ybGQ" to "hello world",
        )
        for ((digits, text) in texts) assertEquals(text, decodeBase64(digits.encodeToByteArray())?.decodeToString())
    }

    @Test
    fun contentComesBackFromItsDigits() {
        for (size in 0 until 200) {
            val content = ByteArray(size) { (it * 37 + 11).toByte() }
            assertContentEquals(content, decodeBase64(base64Lines(content).joinToString("").encodeToByteArray()))
        }
    }
}
