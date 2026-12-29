package dittotrace.board.sync

import dittotrace.model.UuidPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CLM9 = 1
private const val CLM12 = 2
private const val GND = 3
private val LETTERS = 'a'..'p'

class NetFatesTest {
    /** Pins by a letter each. */
    private fun pin(letter: Char) = PinKey(UuidPath(listOf(uuid(letter.code))), "1")

    private fun pins(vararg nets: Pair<Int, String>) = nets.flatMap { (net, pins) -> pins.map { pin(it) to net } }.toMap()

    private fun wanted(open: String, vararg nets: Pair<String, String>): Map<PinKey, String?> =
        nets.flatMap { (net, pins) -> pins.map { pin(it) to net } }.toMap() + open.associate { pin(it) to null }

    private fun net(handle: Int, name: String, copper: Int = 5, hasLoose: Boolean = false, isOwn: Boolean = false) =
        BoardNet(handle, name, isOwn, copper) { hasLoose }

    private fun fates(
        nets: List<BoardNet>,
        taken: Map<PinKey, Int>,
        wanted: Map<PinKey, String?>,
        answers: Map<Int, String?> = emptyMap(),
        names: Set<String> = wanted.values.filterNotNull().toSet(),
    ) = netFates(nets, taken, wanted, names, answers)

    private val two = listOf(net(CLM9, "CLM9"), net(CLM12, "CLM12"))
    private val twoTaken = pins(CLM9 to "abc", CLM12 to "def")

    @Test
    fun aNetThatIsCalledOtherwiseIsTheSame() {
        val fates = fates(two, twoTaken, wanted("", "CLK" to "abc", "CLM12" to "def"))
        assertEquals(mapOf(CLM9 to "CLK", CLM12 to "CLM12"), fates.heirs)
        assertEquals(mapOf("CLK" to CLM9, "CLM12" to CLM12), fates.handles)
        assertTrue(fates.left.isEmpty() && fates.doubts.isEmpty() && fates.merged.isEmpty())
    }

    @Test
    fun netsThatSwapNamesStayTheirPins() {
        val fates = fates(two, twoTaken, wanted("", "CLM12" to "abc", "CLM9" to "def"))
        assertEquals(mapOf(CLM9 to "CLM12", CLM12 to "CLM9"), fates.heirs)
    }

    @Test
    fun aNameThatIsUsedAgainDoesNotTakeTheOldNet() {
        for (open in listOf(wanted("abc", "CLM9" to "def"), wanted("", "CLM9" to "def"))) {
            val fates = fates(two, twoTaken, open)
            assertEquals(mapOf(CLM12 to "CLM9"), fates.heirs)
            assertEquals(listOf(CLM9), fates.left)
            assertTrue(fates.merged.isEmpty() && fates.doubts.isEmpty())
        }
    }

    @Test
    fun aPinThatComesAlongDoesNotBringTheOldNet() {
        val fates = fates(two, twoTaken, wanted("ab", "CLM9" to "cdef"))
        assertEquals(mapOf(CLM12 to "CLM9"), fates.heirs)
        assertEquals(listOf(CLM9), fates.left)
    }

    @Test
    fun pinsThatAreOpenJoinNothing() {
        // What a schematic calls a pin that nothing is joined to is a net by its look only.
        val fates = fates(two, twoTaken, wanted("", "unconnected-(A-Pad1)" to "a", "Net-(B-Pad1)" to "b", "CLM12" to "def"))
        assertEquals(mapOf(CLM12 to "CLM12"), fates.heirs)
        assertEquals(listOf(CLM9), fates.left)
        val open = listOf(net(CLM9, "Net-(A-Pad1)"), net(CLM12, "CLM12"))
        val taken = pins(CLM9 to "a", CLM12 to "def")
        assertEquals("Net-(R9-Pad1)", fates(open, taken, wanted("", "Net-(R9-Pad1)" to "a", "CLM12" to "def")).heirs[CLM9])
        val joined = fates(open, taken, wanted("", "CLM12" to "adef"))
        assertEquals(mapOf(CLM12 to "CLM12"), joined.heirs)
        assertTrue(joined.merged.isEmpty())
    }

    @Test
    fun netsThatAreJoinedGoOnAsTheOneOfTheName() {
        val fates = fates(two, twoTaken, wanted("", "CLM12" to "abcdef"))
        assertEquals(mapOf(CLM9 to CLM12), fates.merged)
        assertEquals(mapOf("CLM12" to CLM12), fates.handles)
        val renamed = fates(listOf(net(CLM9, "CLM9", 9), net(CLM12, "CLM12", 3)), twoTaken, wanted("", "BUS" to "abcdef"))
        assertEquals(mapOf(CLM12 to CLM9), renamed.merged)
    }

    @Test
    fun aSplitNetIsAskedAboutOnlyWhereItMatters() {
        val taken = pins(CLM9 to "abcd")
        val halves = wanted("", "A" to "ab", "B" to "cd")
        assertEquals(mapOf(CLM9 to "A"), fates(listOf(net(CLM9, "CLM9")), taken, halves).heirs)
        val loose = listOf(net(CLM9, "CLM9", hasLoose = true))
        val asked = fates(loose, taken, halves)
        assertEquals(listOf<NetDoubt>(NetDoubt.Split(CLM9, listOf("A", "B"))), asked.doubts)
        assertTrue(asked.heirs.isEmpty() && asked.left.isEmpty())
        assertEquals(mapOf(CLM9 to "B"), fates(loose, taken, halves, mapOf(CLM9 to "B")).heirs)
        // The one of the name goes before the other half, and most of the pins before none.
        assertEquals(mapOf(CLM9 to "CLM9"), fates(loose, taken, wanted("", "CLM9" to "ab", "B" to "cd")).heirs)
        assertEquals(mapOf(CLM9 to "B"), fates(loose, taken, wanted("", "A" to "a", "B" to "bcd")).heirs)
        // Where the name and most of the pins do not say the same, it is not known.
        assertEquals(
            listOf("B", "CLM9"),
            (fates(loose, taken, wanted("", "CLM9" to "a", "B" to "bcd")).doubts.single() as NetDoubt.Split).successors,
        )
    }

    @Test
    fun aNetWhosePartsAreAllGoneIsAskedAboutByName() {
        val taken = pins(GND to "abc")
        val new = wanted("", "GND" to "xy")
        assertEquals(listOf<NetDoubt>(NetDoubt.SameName(GND, "GND")), fates(listOf(net(GND, "GND")), taken, new).doubts)
        assertEquals(mapOf(GND to "GND"), fates(listOf(net(GND, "GND", 0)), taken, new).heirs)
        assertEquals(listOf(GND), fates(listOf(net(GND, "GND")), taken, new, mapOf(GND to null)).left)
        // Another net has that name.
        assertEquals(listOf(GND), fates(listOf(net(GND, "GND"), net(CLM9, "CLM9")), taken + pins(CLM9 to "xy"), new).left)
    }

    @Test
    fun anOwnNetIsNeverMatched() {
        val own = listOf(net(CLM9, "SHIELD", isOwn = true))
        assertTrue(fates(own, emptyMap(), wanted("", "CLK" to "ab")).let { it.left.isEmpty() && it.doubts.isEmpty() })
        assertEquals(listOf<NetDoubt>(NetDoubt.OwnName(CLM9, "SHIELD")), fates(own, emptyMap(), wanted("", "SHIELD" to "ab")).doubts)
    }

    /** Where the pins of [taken] are next, as numbers of nets: mostly as before, with some elsewhere, open or gone. */
    private fun changed(taken: Map<PinKey, Int>, count: Int, random: Random): Map<PinKey, Int?> {
        val now = HashMap<PinKey, Int?>()
        for (pin in LETTERS.map(::pin)) {
            when (random.nextInt(10)) {
                0 -> continue
                1 -> now[pin] = null
                2, 3 -> now[pin] = random.nextInt(count + 2)
                else -> now[pin] = taken[pin]?.minus(1)
            }
        }
        return now
    }

    /** Any nets with any names: a net goes on only where its pins are, and never by its name where that has another's pins. */
    @Test
    fun namesDoNotSayWhichNetItIs() {
        val random = Random(9)
        repeat(3_000) {
            val count = random.nextInt(2, 6)
            val nets = List(count) { net(it + 1, "N$it", random.nextInt(3), random.nextBoolean()) }
            val taken = LETTERS.filter { random.nextInt(8) > 0 }.associate { pin(it) to random.nextInt(count) + 1 }
            val now = changed(taken, count, random)
            val shuffled = List(count + 2) { "N$it" }.shuffled(random)
            val plain = fates(nets, taken, now.mapValues { (_, net) -> net?.let { "N$it" } })
            val renamed = fates(nets, taken, now.mapValues { (_, net) -> net?.let(shuffled::get) })
            for (net in nets) {
                val pins = taken.keys.filter { taken[it] == net.handle && it in now }
                val main = pins.mapNotNull { now[it] }.groupingBy { it }.eachCount().entries.find { it.value * 2 > pins.size }?.key
                for ((fates, name) in listOf<Pair<NetFates, (Int) -> String>>(plain to { n -> "N$n" }, renamed to shuffled::get)) {
                    val heir = fates.heirs[net.handle] ?: continue
                    if (main != null) assertEquals(name(main), heir)
                    val holders = nets.filter { other ->
                        val all = taken.keys.filter { taken[it] == other.handle && it in now }
                        all.count { now[it]?.let(name) == heir } * 2 > all.size
                    }
                    assertTrue(pins.isEmpty() || pins.any { now[it]?.let(name) == heir }, "a net went to where none of its pins are")
                    if (heir == net.name && main == null) assertTrue(holders.isEmpty(), "a net went along with its name")
                }
            }
        }
    }
}
