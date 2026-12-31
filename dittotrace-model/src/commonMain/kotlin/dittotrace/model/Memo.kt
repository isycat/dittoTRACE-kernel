package dittotrace.model

import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Remembers what was worked out for keys. Several threads can ask at once, and none waits for another: at worst two work out the same,
 * and both get what the first of them put here. For what is worked out on demand in something that threads share.
 */
@OptIn(ExperimentalAtomicApi::class)
class Memo<K : Any, V : Any> {
    /** An entry never changes. The entries of one place are a chain, so a new one is put before the others. */
    private class Entry<K, V>(val hash: Int, val key: K, val value: V, val next: Entry<K, V>?)

    private val table = AtomicReference(emptyTable(FIRST_SIZE))
    private val count = AtomicInt(0)

    operator fun get(key: K): V? {
        val hash = spread(key)
        val places = table.load()
        return find(places.loadAt(hash and (places.size - 1)), hash, key)
    }

    /** What is known for [key], or else what [make] gives, which is known from then on. */
    inline fun getOrPut(key: K, make: () -> V): V = get(key) ?: keep(key, make())

    /** Has [value] be known for [key], unless another thread was faster. What is known. */
    fun keep(key: K, value: V): V {
        val hash = spread(key)
        val places = table.load()
        val at = hash and (places.size - 1)
        while (true) {
            val first = places.loadAt(at)
            find(first, hash, key)?.let { return it }
            if (places.compareAndSetAt(at, first, Entry(hash, key, value, first))) break
        }
        if (count.incrementAndFetch() > places.size) grow(places)
        return value
    }

    private fun find(first: Entry<K, V>?, hash: Int, key: K): V? {
        var entry = first
        while (entry != null) {
            if (entry.hash == hash && entry.key == key) return entry.value
            entry = entry.next
        }
        return null
    }

    /** Goes on with a table twice as large as [old]. What another thread puts into the old one meanwhile is worked out again. */
    private fun grow(old: AtomicArray<Entry<K, V>?>) {
        val larger = emptyTable(old.size * 2)
        for (i in 0 until old.size) {
            var entry = old.loadAt(i)
            while (entry != null) {
                val at = entry.hash and (larger.size - 1)
                larger.storeAt(at, Entry(entry.hash, entry.key, entry.value, larger.loadAt(at)))
                entry = entry.next
            }
        }
        table.compareAndSet(old, larger)
    }

    private fun emptyTable(size: Int): AtomicArray<Entry<K, V>?> = AtomicArray(size) { null }

    private fun spread(key: K): Int = key.hashCode().let { it xor (it ushr HALF) }

    private companion object {
        const val FIRST_SIZE = 16
        const val HALF = 16
    }
}
