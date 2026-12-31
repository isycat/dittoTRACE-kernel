package dittotrace.model

/** The content of a file kept in a design. Nothing may change [array] once it is here. */
class Bytes(val array: ByteArray) {
    val size: Int get() = array.size

    override fun equals(other: Any?): Boolean = other is Bytes && array.contentEquals(other.array)

    override fun hashCode(): Int = array.contentHashCode()

    override fun toString(): String = "$size bytes"
}
