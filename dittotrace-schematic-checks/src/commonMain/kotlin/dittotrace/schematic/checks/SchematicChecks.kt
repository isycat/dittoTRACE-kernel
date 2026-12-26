package dittotrace.schematic.checks

import dittotrace.drawing.DrawingSheet
import dittotrace.expressions.Surroundings
import dittotrace.model.UuidPath
import dittotrace.nets.NetClassFinder
import dittotrace.nets.NetPattern
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.connectivity.Net
import dittotrace.schematic.connectivity.NetChainFinder
import dittotrace.schematic.connectivity.Nets
import dittotrace.schematic.simulation.EmbeddedLibraries
import dittotrace.simulation.LibraryFiles
import dittotrace.simulation.ModelLibraries
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign

/**
 * Checks a schematic, and checks it again after edits: of what was found before, only that is looked at again which the edits
 * can have changed. [frame] is the drawing sheet around each sheet, and [models] are the files of simulation models.
 */
class SchematicChecks(
    private val surroundings: Surroundings,
    private val libraries: Libraries? = null,
    private val frame: DrawingSheet? = null,
    private val models: LibraryFiles? = null,
) {
    /** How much was done so far, to see that an edit costs no more than it has to. */
    class Work {
        var checkedSheets: Int = 0
            internal set
        var checkedNets: Int = 0
            internal set
        var checkedGroups: Int = 0
            internal set
    }

    /** What the last check was of. */
    private class Checked(
        val schematic: Schematic,
        val nets: Nets,
        val settings: CheckSettings,
        val variant: String,
        val chainClasses: List<NetPattern>,
    )

    /** What was found on a chain with these nets. */
    private class OnChain(val nets: List<Net>, val violations: List<Violation>)

    val work: Work = Work()

    private var last: Checked? = null
    private var known = libraries?.let(::KnownLibraries)
    private var knownModels: ModelLibraries? = null
    private val totals = HashMap<Int, NetTotals>()
    private val ofSheets = HashMap<UuidPath, List<Violation>>()
    private val ofNets = HashMap<Int, List<Violation>>()
    private val ofChains = HashMap<String, OnChain>()
    private val chainFinder = NetChainFinder()
    private val groups = GroupCheck.ALL.map { Groups(it) }
    private val readingElsewhere = HashMap<String, Pair<SheetFile, Boolean>>()

    /** Makes the next check read the libraries again. */
    fun forgetLibraries() {
        known = libraries?.let(::KnownLibraries)
        last = null
    }

    /**
     * What is wrong with [schematic], whose [nets] are given, by the pages it is on. A check that is stopped leaves nothing
     * behind, so the next one looks at everything.
     */
    fun check(
        schematic: Schematic,
        nets: Nets,
        settings: CheckSettings = CheckSettings(),
        variant: String = "",
        stop: StopSign = StopSign.NEVER,
        progress: Progress = Progress.NONE,
    ): List<Violation> {
        if (last?.schematic?.embedded !== schematic.embedded) {
            last = null
            knownModels = models?.let { ModelLibraries(EmbeddedLibraries(schematic.embedded, it)) }
        }
        val symbols = PlacedSymbols(schematic, variant)
        val chains = chainFinder.find(symbols, nets)
        val chainClasses = chains.patterns(schematic.settings.netClasses)
        val classes = NetClassFinder(nets.withLabelClasses(schematic.settings.netClasses), chainClasses)
        val texts = SchematicTexts(symbols, surroundings, nets.facts(classes))
        val design = Design(Wiring(nets, chains, totals), settings, symbols, texts, known, knownModels)
        val places = schematic.hierarchy.places.filter { schematic.fileAt(it) != null }
        val before = last?.takeIf {
            it.schematic.hierarchy === schematic.hierarchy && it.schematic.settings === schematic.settings && it.settings == settings &&
                it.variant == variant && it.chainClasses == chainClasses && !hasSharedSuffixes(schematic)
        }
        last = null
        if (before == null) forget()
        val changedNets = netsSince(before?.nets, nets)
        val sheets = if (before == null) places else sheetsToCheck(places, before, design, changedNets)
        val stages = Stages(progress, WEIGHTS)
        stages.each(SHEETS, sheets, stop) { checkSheet(design, it) }
        stages.each(NETS, changedNets + sheets.flatMap { netsOn(nets, it) } + netsOfChangedChains(design), stop) { checkNet(design, it) }
        stages.each(GROUPS, groups, stop) { work.checkedGroups += it.judge(design) }
        stages.end()
        last = Checked(schematic, nets, settings, variant, chainClasses)
        return result(schematic, settings)
    }

    private inline fun <T> Stages.each(stage: Int, all: Collection<T>, stop: StopSign, check: (T) -> Unit) {
        begin(stage, all.size)
        for (one in all) {
            stop.check()
            check(one)
            step()
        }
    }

    private fun forget() {
        totals.clear()
        ofSheets.clear()
        ofNets.clear()
        ofChains.clear()
        groups.forEach { it.clear() }
    }

    /** Whether references depend on what is on other sheets. */
    private fun hasSharedSuffixes(schematic: Schematic) =
        schematic.settings.usesReferenceSuffixes && schematic.hierarchy.hasReferenceSuffixes

    private fun netsSince(before: Nets?, now: Nets): Set<Int> {
        if (before == null) return now.all.items.mapTo(LinkedHashSet()) { it.id }
        val changed = LinkedHashSet<Int>()
        now.all.changesSince(before.all) { id, _, _ -> changed += id }
        return changed
    }

    private fun netsOn(nets: Nets, place: SheetPlace): List<Int> =
        nets.sheet(place.path)?.let { sheet -> sheet.subnets.indices.map(sheet::netOf) }.orEmpty()

    private fun sheetsToCheck(places: List<SheetPlace>, before: Checked, design: Design, nets: Set<Int>): List<SheetPlace> {
        val schematic = design.schematic
        val changed = HashSet<UuidPath>()
        for (place in places) if (schematic.fileAt(place) !== before.schematic.fileAt(place)) changed += place.path
        fun add(net: Net?) = net?.subnets.orEmpty().forEach { changed += it.place.path }
        for (id in nets) {
            add(before.nets.all.find(id))
            add(design.nets.all.find(id))
        }
        val files = places.filter { it.path in changed }.mapTo(HashSet()) { it.file }
        val near = HashSet<UuidPath>()
        for (place in places) {
            val parent = place.parent?.path ?: continue
            if (place.path in changed) near += parent
            if (parent in changed) near += place.path
        }
        val isAny = changed.isNotEmpty()
        return places.filter { it.file in files || it.path in near || (isAny && readsElsewhere(schematic, it)) }
    }

    private fun readsElsewhere(schematic: Schematic, place: SheetPlace): Boolean {
        val file = schematic.fileAt(place) ?: return false
        val path = checkNotNull(place.file)
        readingElsewhere[path]?.let { (of, reads) -> if (of === file) return reads }
        return file.readsOtherSheets().also { readingElsewhere[path] = file to it }
    }

    private fun checkSheet(design: Design, place: SheetPlace) {
        work.checkedSheets++
        val file = design.schematic.fileAt(place) ?: return
        val nets = design.nets.sheet(place.path) ?: return
        val scope = SheetScope(design, place, file, nets)
        scope.checkSubnets()
        scope.checkUnconnectedPins()
        scope.checkCrossings()
        scope.checkPinsOfSymbols()
        scope.checkHierarchy()
        scope.checkLabelTexts()
        scope.checkSheetNames()
        scope.checkFields()
        scope.checkReferenceSuffixes()
        scope.checkGrid()
        scope.checkTexts()
        frame?.let(scope::checkFrame)
        scope.checkLibraries()
        scope.checkPinMaps()
        scope.checkModels()
        for (group in groups) group.collect(scope)
        ofSheets[place.path] = scope.findings.violations
    }

    private fun checkNet(design: Design, id: Int) {
        val net = design.nets.all.find(id)
        if (net == null) {
            ofNets -= id
            totals -= id
            return
        }
        work.checkedNets++
        val findings = Findings(design.settings)
        design.checkPins(net, findings)
        if (findings.violations.isEmpty()) ofNets -= id else ofNets[id] = findings.violations
    }

    /** Checks the chains that are not what they were, and gives the nets that are or were in them. */
    private fun netsOfChangedChains(design: Design): Set<Int> {
        val touched = LinkedHashSet<Int>()
        val present = design.chains.chosen.associateBy { it.name }
        for (name in ofChains.keys - present.keys) ofChains.remove(name)?.nets?.mapTo(touched) { it.id }
        for ((name, chain) in present) {
            val nets = chain.nets.map(design.nets::get)
            val before = ofChains[name]
            if (before != null && before.nets.size == nets.size && nets.indices.all { nets[it] === before.nets[it] }) continue
            before?.nets?.mapTo(touched) { it.id }
            touched += chain.nets
            val findings = Findings(design.settings)
            design.checkChain(name, nets, findings)
            ofChains[name] = OnChain(nets, findings.violations)
        }
        return touched
    }

    private fun result(schematic: Schematic, settings: CheckSettings): List<Violation> {
        val all =
            ofSheets.values.flatten() + ofNets.values.flatten() + ofChains.values.flatMap { it.violations } +
                groups.flatMap { it.violations }
        fun page(path: UuidPath) = schematic.hierarchy[path]?.number ?: Int.MAX_VALUE
        val order = compareBy<Violation>({ page(it.sheet) }, { it.check }, { it.at.y }, { it.at.x }, { it.text })
            .then { a, b -> compareAll(a.items, b.items) }
        val seen = HashSet<List<Any?>>()
        val sorted = all.sortedWith(order).filter {
            it.isOfOnePlace || seen.add(listOf(schematic.hierarchy[it.sheet]?.file, it.check, it.items, it.text))
        }
        return Exclusions(settings.exclusions).applyTo(sorted)
    }

    private fun <T : Comparable<T>> compareAll(a: List<T>, b: List<T>): Int {
        for (i in 0..<minOf(a.size, b.size)) a[i].compareTo(b[i]).let { if (it != 0) return it }
        return a.size.compareTo(b.size)
    }

    private companion object {
        // The stages of a check, and how long they take next to each other.
        const val SHEETS = 0
        const val NETS = 1
        const val GROUPS = 2
        val WEIGHTS = listOf(7, 2, 1)
    }
}

/** What the sheets have of one kind, and what was found wrong with it, by key. */
private class Groups<F : Any>(private val check: GroupCheck<F>) {
    private val facts = HashMap<String, HashMap<UuidPath, Pair<SheetPlace, MutableList<F>>>>()
    private val keys = HashMap<UuidPath, Set<String>>()
    private val touched = LinkedHashSet<String>()
    private val found = HashMap<String, List<Violation>>()

    val violations: List<Violation> get() = found.values.flatten()

    fun clear() {
        facts.clear()
        keys.clear()
        touched.clear()
        found.clear()
    }

    fun collect(sheet: SheetScope) {
        if (check.checks.none(sheet.findings::isOn)) return
        val path = sheet.place.path
        for (key in keys[path].orEmpty()) {
            facts[key]?.remove(path)
            touched += key
        }
        val now = HashSet<String>()
        check.collect(sheet) { key, fact ->
            facts.getOrPut(key) { HashMap() }.getOrPut(path) { sheet.place to mutableListOf() }.second += fact
            now += key
        }
        keys[path] = now
        touched += now
    }

    /** Judges what was touched since the last time, and gives the number of groups that were. */
    fun judge(design: Design): Int {
        val count = touched.size
        for (key in touched) {
            val bySheet = facts[key].orEmpty()
            if (bySheet.isEmpty()) {
                facts -= key
                found -= key
                continue
            }
            val findings = Findings(design.settings)
            check.judge(design, bySheet.values.sortedBy { it.first.number }.flatMap { it.second }, findings)
            if (findings.violations.isEmpty()) found -= key else found[key] = findings.violations
        }
        touched.clear()
        return count
    }
}
