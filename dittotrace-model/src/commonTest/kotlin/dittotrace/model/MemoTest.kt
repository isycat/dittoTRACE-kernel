package dittotrace.model

import dittotrace.work.mapInParallel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class MemoTest {
    @Test
    fun keepsWhatWasPutFirst() {
        val memo = Memo<String, List<Int>>()
        assertNull(memo["a"])
        val first = memo.getOrPut("a") { listOf(1) }
        assertSame(first, memo.getOrPut("a") { listOf(2) })
        assertSame(first, memo.keep("a", listOf(3)))
        assertSame(first, memo["a"])
    }

    @Test
    fun knowsAllOfManyKeys() {
        val memo = Memo<Int, String>()
        for (i in 0 until MANY) memo.getOrPut(i) { "$i" }
        for (i in 0 until MANY) assertEquals("$i", memo[i])
    }

    /** Keys whose hashes are the same are still told apart. */
    @Test
    fun tellsKeysOfOneHashApart() {
        val memo = Memo<String, String>()
        for (key in listOf("Aa", "BB", "AaAa", "BBBB", "AaBB")) memo.getOrPut(key) { key }
        for (key in listOf("Aa", "BB", "AaAa", "BBBB", "AaBB")) assertEquals(key, memo[key])
    }

    @Test
    fun servesManyThreadsAtOnce() {
        val memo = Memo<Int, String>()
        val wrong = mapInParallel(TURNS) { turn ->
            (0 until MANY).count {
                memo.getOrPut((it + turn) % MANY) { "${(it + turn) % MANY}" } !=
                    "${(it + turn) % MANY}"
            }
        }
        assertEquals(0, wrong.sum())
    }

    private companion object {
        const val MANY = 5000
        const val TURNS = 16
    }
}
