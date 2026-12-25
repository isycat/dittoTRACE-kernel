package dittotrace.snapping

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.packing.murmurHash128

/** Names something to snap to, the same each time it is found, so that a drag can hold on to it. */
data class SnapId(val kind: Kind, val target: Uuid, val feature: Int = 0, val branch: Int = 0) : Comparable<SnapId> {
    enum class Kind {
        ITEM,
        ANCHOR,
        CONSTRUCTED_ANCHOR,
        OWN_SEGMENT,
        OWN_END,
        OWN_POINT,
        CONSTRUCTION,
        CROSSING,
        TANGENT,
        NORMAL,
        ANGLE_BRANCH,
        BOUNDS_X,
        BOUNDS_Y,
        POINT_X,
        POINT_Y,
        EQUAL_GAP_X,
        EQUAL_GAP_Y,
        COPIED_GAP_X,
        COPIED_GAP_Y,
        GRID_X,
        GRID_Y,
        ANGLE_GRID,
    }

    /** The name of something that follows from what this names. */
    fun derived(kind: Kind, feature: Int = 0, branch: Int = 0): SnapId = SnapId(kind, fingerprint(), feature, branch)

    override fun compareTo(other: SnapId): Int = compareValuesBy(this, other, { it.kind }, { it.target }, { it.feature }, { it.branch })

    private fun fingerprint() =
        Digest(UUID_BYTES + NUMBERS * Int.SIZE_BYTES).add(target).add(kind.ordinal).add(feature).add(branch).hash(DERIVED)

    companion object {
        private const val UUID_BYTES = 16
        private const val NUMBERS = 3
        private const val DERIVED = 0x53494446
        private const val PAIR = 0x53494450
        private const val POINT = 0x534E4150
        private const val TOGETHER = 0x53494443

        /** The name of a place where two things meet, whichever comes first. */
        fun crossing(one: SnapId, other: SnapId, branch: Int): SnapId {
            val target = Digest(2 * UUID_BYTES).add(minOf(one, other).fingerprint()).add(maxOf(one, other).fingerprint()).hash(PAIR)
            return SnapId(Kind.CROSSING, target, 0, branch)
        }

        fun of(kind: Kind, p: Point, feature: Int = 0): SnapId {
            val digest = Digest((NUMBERS + 1) * Int.SIZE_BYTES).add(kind.ordinal).add(p.x).add(p.y).add(feature)
            return SnapId(kind, digest.hash(POINT), feature)
        }

        /** The name of what several [targets] share, in whatever order they come. */
        fun together(kind: Kind, targets: List<Uuid>, feature: Int = 0): SnapId {
            val digest = Digest(targets.size * UUID_BYTES + NUMBERS * Int.SIZE_BYTES).add(kind.ordinal).add(targets.size)
            targets.sorted().forEach(digest::add)
            return SnapId(kind, digest.add(feature).hash(TOGETHER), feature)
        }
    }
}

/** Collects the bytes that a name is made from. */
private class Digest(size: Int) {
    private val bytes = ByteArray(size)
    private var end = 0

    fun add(value: Int): Digest {
        repeat(Int.SIZE_BYTES) { bytes[end++] = (value ushr (it * Byte.SIZE_BITS)).toByte() }
        return this
    }

    fun add(id: Uuid): Digest {
        for (part in longArrayOf(id.high, id.low)) {
            for (at in Long.SIZE_BYTES - 1 downTo 0) bytes[end++] = (part ushr (at * Byte.SIZE_BITS)).toByte()
        }
        return this
    }

    fun hash(seed: Int): Uuid = murmurHash128(bytes, seed).let { (first, second) -> Uuid(turned(first), turned(second)) }

    /** The number with its bytes the other way round, as the hash lies in memory. */
    private fun turned(value: Long): Long {
        var result = 0L
        for (at in 0 until Long.SIZE_BYTES) result = (result shl Byte.SIZE_BITS) or ((value ushr (at * Byte.SIZE_BITS)) and BYTE)
        return result
    }
}

private const val BYTE = 0xFFL
