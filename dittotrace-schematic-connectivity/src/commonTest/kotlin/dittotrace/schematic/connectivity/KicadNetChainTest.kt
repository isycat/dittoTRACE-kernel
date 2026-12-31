package dittotrace.schematic.connectivity

import dittotrace.drawing.Color
import dittotrace.geometry.Point
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.nets.NetClass
import dittotrace.nets.NetClassFinder
import dittotrace.nets.NetClasses
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.NetChain
import dittotrace.schematic.Passthrough
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.files.loadSchematic
import dittotrace.schematic.files.saveSchematic
import dittotrace.schematic.withNetChain
import dittotrace.schematic.withRenamedNetChain
import dittotrace.schematic.withoutNetChain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Chains of nets, in the schematics that KiCad's tests of them use. */
class KicadNetChainTest {
    private val finder = NetChainFinder()

    private fun chainsOf(schematic: Schematic, nets: Nets = netsOf(schematic)): NetChains = finder.find(PlacedSymbols(schematic), nets)

    private fun Schematic.symbol(reference: String) = items<Symbol>().first { symbol -> symbol.instances.any { it.reference == reference } }

    /** With the one chain that there could be, called [name]. */
    private fun Schematic.withChain(name: String, change: (NetChain) -> NetChain = { it }): Schematic =
        checkNotNull(withNetChain(change(chainsOf(this).possible.first().chain).copy(name = name)))

    @Test
    fun aSignalGoesThroughPartsInALine() {
        val expected = mapOf(
            "net_chains_four_nets" to listOf(4),
            "net_chains_branching_longer" to listOf(4),
            "net_chains_branching_no_power" to listOf(4, 4),
            "net_chains_branching_named" to listOf(2),
            "net_chains_branching_named2" to listOf(2, 2),
        )
        for ((name, sizes) in expected) {
            val possible = chainsOf(kicadSchematic(name)).possible
            assertEquals(sizes.size to sizes.max(), possible.size to possible.maxOf { it.nets.size }, name)
        }
        for (name in listOf(
            "net_chains_with_pullup" to "VCC",
            "net_chains_with_bypass" to "GND",
            "net_chains_branching_no_power" to "GND",
        )) {
            val possible = chainsOf(kicadSchematic(name.first)).possible
            assertTrue(possible.isNotEmpty() && possible.none { chain -> chain.chain.nets.any { it.removePrefix("/") == name.second } })
        }
        val named = chainsOf(kicadSchematic("net_chains_branching_named2")).possible
        assertTrue(named.all { chain -> chain.chain.nets.map { it.last() }.distinct().size == 1 })
    }

    @Test
    fun aLabelNamesAChainWhateverTheOrder() {
        val schematic = kicadSchematic("net_chains_four_nets_labeled")
        assertEquals("SIG" to 4, chainsOf(schematic).possible.single().let { it.name to it.nets.size })
        val label = schematic.items<Label>().first()
        for ((first, second) in listOf("AAA" to "ZZZ", "ZZZ" to "AAA")) {
            val edited = Edited(schematic)
            edited.edit(label.id) { label.copy(content = label.content.copy(text = first)) }
            edited.add(schematic.tops[0].file, label.copy(id = Uuid.random(), content = label.content.copy(text = second)))
            assertEquals("AAA", chainsOf(edited.schematic).possible.single().name)
        }
    }

    @Test
    fun everySheetThatShowsAFileHasItsOwnChains() {
        val one = kicadSchematic("net_chains_four_nets_labeled")
        val top = one.tops[0]
        val second = top.copy(id = Uuid.random(), name = "Second")
        val both = one.withTops(listOf(top, second)).let { all ->
            all.withFiles(
                all.files.mapValues { (_, file) ->
                    file.copy(
                        items = file.items.edited {
                            file.items.forEach { at, item ->
                                if (item is Symbol) {
                                    val copies = item.instances.map {
                                        it.copy(
                                            path = UuidPath(listOf(second.id) + it.path.steps.drop(1)),
                                        )
                                    }
                                    set(at, item.copy(instances = item.instances + copies))
                                }
                            }
                        },
                    )
                },
            )
        }
        val nets = netsOf(both)
        val chains = chainsOf(both, nets)
        assertEquals(listOf(4 to 3, 4 to 3), chains.possible.map { it.nets.size to it.symbols.size })
        val (a, b) = chains.possible
        assertEquals(emptySet(), a.nets intersect b.nets)
        for (chain in chains.possible) {
            assertEquals("SIG", chain.name)
            assertEquals(1, setOf(chain.chain.from?.path, chain.chain.to?.path).size)
        }
        val firstPin = both.symbol("R1").pins.first().id
        val paths = both.hierarchy.places.map { it.path }
        val (netA, netB) = paths.map { checkNotNull(nets.netOf(it, firstPin)) }
        assertNull(chains.between(netA, netB))
        assertNotNull(chains.between(netA, netA))
        val byReference = a.chain.copy(
            name = "X",
            from = a.chain.from?.copy(pin = null, path = null),
            to = a.chain.to?.copy(pin = null, path = null),
        )
        assertEquals(emptySet(), chainsOf(checkNotNull(both.withNetChain(byReference))).chosen.single().nets)
        val chosen = checkNotNull(both.withNetChain(a.chain.copy(name = "FIRST"))?.withNetChain(b.chain.copy(name = "SECOND")))
        val found = chainsOf(chosen)
        assertEquals(listOf(a.nets.size, b.nets.size), found.chosen.map { it.nets.size })
        val (at, other) = if (a.chain.from?.path == paths[0]) paths else paths.reversed()
        assertNull(found.withEnd("FIRST", true, NetChain.End("R1", "1", firstPin, other)))
        assertNotNull(found.withEnd("FIRST", true, NetChain.End("R1", "1", firstPin, at)))
    }

    @Test
    fun aChainKeepsWhatIsSaidOfItWhileNetsChange() {
        val schematic = kicadSchematic("net_chains_four_nets").withChain("CHAIN") {
            it.copy(netClass = "DDR", color = Color(1.0, 0.5, 0.25, 1.0))
        }
        val edited = Edited(schematic)
        val before = chainsOf(edited.schematic, edited.nets).chosen.single()
        assertEquals(4, before.nets.size)
        assertEquals("DDR" to Color(1.0, 0.5, 0.25, 1.0), before.chain.netClass to before.chain.color)
        val from = checkNotNull(before.chain.from)
        val symbol = schematic.symbol(from.reference)
        edited.edit(symbol.id) { symbol.copy(instances = symbol.instances.map { it.copy(reference = "R900") }) }
        val after = chainsOf(edited.schematic, edited.nets).chosen.single()
        assertEquals(from.copy(reference = "R900"), after.chain.from)
        assertEquals(before.nets.size to before.symbols, after.nets.size to after.symbols)

        val upToDate = edited.schematic.withNetChains(chainsOf(edited.schematic, edited.nets).upToDate)
        val files = saveSchematic(upToDate)
        val loaded = checkNotNull(loadSchematic(upToDate.tops[0].file, read = files::get)).schematic
        assertEquals(NetChain.End("R900", from.number), loaded.netChains.single().from)
        assertEquals(after.chain.nets, chainsOf(loaded).chosen.single().chain.nets)

        edited.edit(symbol.id) { null }
        val broken = chainsOf(edited.schematic, edited.nets).chosen.single()
        assertEquals(0 to 0, broken.nets.size to broken.symbols.size)
    }

    @Test
    fun aChainCanEndAtAnotherPinOfItsNets() {
        val schematic = kicadSchematic("net_chains_four_nets").withChain("CHAIN")
        val nets = netsOf(schematic)
        val chains = chainsOf(schematic, nets)
        val chain = chains.chosen.single()
        val from = checkNotNull(chain.chain.from)
        val path = checkNotNull(from.path)
        val net = checkNotNull(nets.netOf(path, checkNotNull(from.pin)))
        val other = net.subnets.flatMap { it.members }.first { it.pin != null && it.id != from.pin }
        val end = NetChain.End("", checkNotNull(other.pin).number, other.id, path)
        assertNull(chains.withEnd("CHAIN", false, from))
        val changed = schematic.withNetChains(listOf(checkNotNull(chains.withEnd("CHAIN", true, end))))
        val found = chainsOf(changed).chosen.single()
        assertEquals(other.id, found.chain.from?.pin)
        assertTrue(found.chain.from?.reference?.isNotEmpty() == true)
        assertEquals(chain.chain.to to 4, found.chain.to to found.nets.size)
    }

    @Test
    fun netsCanBeMadeAChainThatNoPartsJoin() {
        val schematic = kicadSchematic("net_chains_four_nets")
        val nets = netsOf(schematic)
        val pins = nets.netsOfPins(schematic).entries.sortedBy { it.key }
        val (first, netA) = pins.first()
        val (second, netB) = pins.first { it.value != netA && it.key.substringBefore('.') != first.substringBefore('.') }
        fun end(pin: String) = pin.split('.').let { NetChain.End(it[0], it[1]) }
        val blocked = schematic.withFiles(
            schematic.files.mapValues { (_, file) ->
                file.copy(
                    items = file.items.edited {
                        file.items.forEach { at, item -> if (item is Symbol) set(at, item.copy(passthrough = Passthrough.BLOCK)) }
                    },
                )
            },
        )
        val chain = NetChain("MANUAL", end(first), end(second), nets = setOf(netA, netB))
        assertNull(blocked.withNetChain(chain.copy(name = "BAD NAME")))
        assertNull(blocked.withNetChain(chain.copy(name = "")))
        val made = checkNotNull(blocked.withNetChain(chain))
        assertNull(made.withNetChain(chain))
        assertNull(made.withNetChain(chain.copy(name = "SECOND", nets = setOf(netA))))
        val found = chainsOf(made)
        assertEquals(emptyList(), found.possible)
        assertEquals(setOf(netA, netB), checkNotNull(found["MANUAL"]).chain.nets)
        val madeNets = netsOf(made)
        assertEquals("MANUAL", chainsOf(made, madeNets).of(checkNotNull(madeNets[netB]))?.name)
        assertTrue(checkNotNull(found["MANUAL"]).symbols.size >= 2)

        val renamed = checkNotNull(made.withRenamedNetChain("MANUAL", "OTHER"))
        assertNull(renamed.withRenamedNetChain("MANUAL", "X"))
        assertNull(renamed.withRenamedNetChain("OTHER", "NOT GOOD"))
        assertEquals(setOf(netA, netB), checkNotNull(chainsOf(renamed)["OTHER"]).chain.nets)
        assertEquals(emptyList(), renamed.withoutNetChain("OTHER").netChains)
    }

    @Test
    fun theClassOfAChainFollowsItsName() {
        val schematic = kicadSchematic("net_chains_four_nets").withChain("OLD")
        val classes = NetClasses(chainClasses = mapOf("OLD" to "DDR"), chainNetClasses = mapOf("OLD" to "FAST"))
        val withClasses = schematic.withSettings(schematic.settings.copy(netClasses = classes))
        val renamed = checkNotNull(withClasses.withRenamedNetChain("OLD", "NEW")).settings.netClasses
        assertEquals(mapOf("NEW" to "DDR") to mapOf("NEW" to "FAST"), renamed.chainClasses to renamed.chainNetClasses)
        assertEquals(NetClasses(), withClasses.withoutNetChain("OLD").settings.netClasses)
    }

    @Test
    fun theNetsOfAChainAreInItsNetClass() {
        val schematic = kicadSchematic("net_chains_four_nets").withChain("CHAIN") { it.copy(netClass = "HighSpeed") }
        val chains = chainsOf(schematic)
        val names = chains.chosen.single().chain.nets
        fun classesWith(classes: NetClasses) =
            NetClassFinder(classes, chains.patterns(classes)).let { finder -> names.map { finder[it].values.name }.toSet() }
        assertEquals(setOf("HighSpeed"), classesWith(NetClasses(classes = mapOf("HighSpeed" to NetClass("HighSpeed")))))
        assertEquals(setOf(NetClass.DEFAULT_NAME), classesWith(NetClasses()))
    }

    @Test
    fun anEditReadsOnlySheetsWithOtherNets() {
        val edited = Edited(kicadSchematic("netlists/video/video"))
        val reader = NetChainFinder()
        reader.find(PlacedSymbols(edited.schematic), edited.nets)
        val sheets = edited.schematic.hierarchy.places.size
        assertEquals(sheets, reader.readSheets)
        edited.add(checkNotNull(edited.schematic.hierarchy.places.last().file), wire(Point(9000000, 9000000), Point(9100000, 9000000)))
        reader.find(PlacedSymbols(edited.schematic), edited.nets)
        assertEquals(sheets + 1, reader.readSheets)
    }

    @Test
    fun theEndsAreThePinsFarthestApart() {
        val pins = List(40) { LibraryPin("${it + 1}", "", PinType.PASSIVE, at = Point((it * 37 % 40) * 12700, (it * it % 40) * 12700)) }
        val wires = pins.zipWithNext { a, b -> wire(a.at, b.at) }
        val two =
            TestPart(
                "R1",
                Point(-1270000, 0),
                LibraryPin("1", "", PinType.PASSIVE),
                LibraryPin("2", "", PinType.PASSIVE, at = Point(127000, 0)),
            )
        val start = pins.first().at
        val lead =
            listOf(
                wire(Point(-1143000, 0), Point(-1000000, 0)),
                wire(Point(-1000000, 0), start),
                wire(Point(-2540000, 0), Point(-1270000, 0)),
            )
        val schematic = schematicOf(TestPart("U1", Point.ZERO, *pins.toTypedArray()), two, *wires.toTypedArray(), *lead.toTypedArray())
        val chain = chainsOf(schematic).possible.single().chain
        val all = pins.map { "U1.${it.number}" to it.at } + listOf("R1.1" to Point(-1270000, 0), "R1.2" to Point(-1143000, 0))
        val at = all.toMap()
        fun position(end: NetChain.End?) = at.getValue("${end?.reference}.${end?.number}")
        val best = all.maxOf { a -> all.maxOf { it.second.squaredDistanceTo(a.second) } }
        assertEquals(best, position(chain.from).squaredDistanceTo(position(chain.to)))
    }
}
