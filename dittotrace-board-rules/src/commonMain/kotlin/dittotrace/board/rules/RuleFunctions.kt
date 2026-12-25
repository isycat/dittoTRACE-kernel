package dittotrace.board.rules

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.geometry.collides
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.subtract
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.matchesWildcards

/** What an answer about an item can depend on that is no part of it, nor the footprint it is in. */
internal enum class OtherThings {
    NONE,

    /** What the net of the item joins. */
    NET,
    FOOTPRINTS,
    AREAS,
    ANYTHING,
}

/** A function that conditions can ask of an item. */
internal class RuleFunction(
    val argumentCount: Int,
    /** What is said where an argument is empty, by its number; empty where it may be. */
    private val missing: List<String> = emptyList(),
    /** The answer where it can not be asked. */
    val nothing: RuleValue = RuleValue.NO,
    val isAboutPlaces: Boolean = false,
    val isAboutNets: Boolean = false,
    val others: OtherThings = OtherThings.NONE,
    private val answer: Answer,
) {
    fun interface Answer {
        fun of(question: RuleQuestion, item: PlacedItem, arguments: List<String>): RuleValue
    }

    fun missing(argument: Int): String? = missing.getOrNull(argument)

    fun answer(question: RuleQuestion, item: PlacedItem, arguments: List<String>): RuleValue = answer.of(question, item, arguments)

    companion object {
        /** The function that conditions call [name], in small or capital letters. */
        fun find(name: String): RuleFunction? = RuleFunctions.all[name.lowercase()]
    }
}

internal object RuleFunctions {
    /** The functions that look for footprints or areas near an item. */
    enum class Selector { COURTYARD, FRONT_COURTYARD, BACK_COURTYARD, AREA, KEEPOUT, ENCLOSED }

    val all: Map<String, RuleFunction> by lazy {
        HashMap<String, RuleFunction>().also {
            it.addPlaces()
            it.addKinds()
            it.addMemberships()
            it.addNets()
            it.addChainsAndClasses()
            it.addTexts()
        }
    }

    private fun MutableMap<String, RuleFunction>.add(vararg names: String, function: (String) -> RuleFunction) =
        names.forEach { put(it.lowercase(), function(it)) }

    private fun yes(value: Boolean) = RuleValue.of(value)

    private fun MutableMap<String, RuleFunction>.addPlaces() {
        fun place(selector: Selector, missing: String, vararg names: String, test: (RuleQuestion, PlacedItem, String) -> Boolean) =
            add(*names) { name ->
                val others = if (selector in COURTYARDS) OtherThings.FOOTPRINTS else OtherThings.AREAS
                RuleFunction(1, listOf("Missing $missing argument to $name()."), isAboutPlaces = true, others = others) {
                        question,
                        item,
                        (text),
                    ->
                    val isTransient = item.key.handle < 0
                    yes(
                        if (isTransient || text == "A" || text == "B") {
                            test(question, item, text)
                        } else {
                            question.memo.remembered(selector, question, item.key, text) { test(question, item, text) }
                        },
                    )
                }
            }
        place(Selector.COURTYARD, FOOTPRINT, "intersectsCourtyard", "insideCourtyard") { question, item, text ->
            question.anyFootprint(item, text) {
                it.form.frontCourtyard.area.meets(item, question) ||
                    it.form.backCourtyard.area.meets(item, question)
            }
        }
        place(Selector.FRONT_COURTYARD, FOOTPRINT, "intersectsFrontCourtyard", "insideFrontCourtyard") { question, item, text ->
            question.anyFootprint(item, text) {
                (if (it.item.isOnBack) it.form.backCourtyard else it.form.frontCourtyard).area.meets(item, question)
            }
        }
        place(Selector.BACK_COURTYARD, FOOTPRINT, "intersectsBackCourtyard", "insideBackCourtyard") { question, item, text ->
            question.anyFootprint(item, text) {
                (if (it.item.isOnBack) it.form.frontCourtyard else it.form.backCourtyard).area.meets(item, question)
            }
        }
        place(Selector.AREA, AREA, "intersectsArea") { question, item, text ->
            question.anyArea(item, text) { question.meetsArea(item, it, false) }
        }
        place(Selector.KEEPOUT, AREA, "intersectsKeepout", "insideArea") { question, item, text ->
            question.anyArea(item, text) { question.meetsArea(item, it, true) }
        }
        place(Selector.ENCLOSED, AREA, "enclosedByArea") { question, item, text ->
            question.anyArea(item, text) { question.isInArea(item, it) }
        }
    }

    private fun MutableMap<String, RuleFunction>.addKinds() {
        add("existsOnLayer") {
            RuleFunction(1, listOf("Missing layer name argument to $it().")) { question, item, (name) ->
                val layers = question.memo.layers(name)
                if (layers.isEmpty()) question.report("Unrecognized layer '$name'")
                yes(item.layers.intersects(layers))
            }
        }
        add("isPlated") {
            RuleFunction(0) { _, item, _ -> yes(item is ViaItem || (item is PadItem && item.item.kind == Pad.Kind.PLATED_HOLE)) }
        }
        fun via(name: String, vararg kinds: Via.Kind) = add(name) {
            RuleFunction(0) { _, item, _ -> yes(item is ViaItem && item.item.kind in kinds) }
        }
        via("isMicroVia", Via.Kind.MICRO)
        via("isBlindVia", Via.Kind.BLIND)
        via("isBuriedVia", Via.Kind.BURIED)
        via("isBlindBuriedVia", Via.Kind.BLIND, Via.Kind.BURIED)
        add("isStackedVia") {
            RuleFunction(0, others = OtherThings.ANYTHING) { question, item, _ ->
                yes(item is ViaItem && item.item.kind == Via.Kind.MICRO && item.key.handle in question.facts.microviaStacks)
            }
        }
    }

    private fun MutableMap<String, RuleFunction>.addMemberships() {
        add("memberOfGroup", "memberOf") {
            RuleFunction(1, listOf("Missing group name argument to memberOfGroup()."), others = OtherThings.ANYTHING) {
                    question,
                    item,
                    (name),
                ->
                yes(question.facts.groups(item).any { matchesWildcards(name, it.name) })
            }
        }
        add("memberOfFootprint") {
            RuleFunction(1, listOf("Missing footprint argument (reference designator) to $it().")) { question, item, (name) ->
                yes(item.footprint?.let { footprint -> question.fits(footprint, name) } == true)
            }
        }
        add("memberOfSheet") {
            RuleFunction(1, listOf("Missing sheet name argument to $it().")) { _, item, (name) ->
                val sheet = item.owner?.origin?.sheetName?.removeSuffix("/")
                val wanted = name.removeSuffix("/")
                yes(sheet != null && (matchesWildcards(wanted, sheet) || (wanted.isEmpty() && sheet.isEmpty())))
            }
        }
        add("memberOfSheetOrChildren") {
            RuleFunction(1, listOf("Missing sheet name argument to $it().")) { _, item, (name) ->
                val sheet = item.owner?.origin?.sheetName?.removeSuffix("/")?.pathParts()
                val wanted = name.removeSuffix("/").pathParts()
                yes(sheet != null && wanted.size <= sheet.size && wanted.indices.all { matchesWildcards(wanted[it], sheet[it]) })
            }
        }
        add("hasComponentClass") {
            RuleFunction(1, listOf("Missing component class name argument to $it()."), others = OtherThings.ANYTHING) {
                    question,
                    item,
                    (name),
                ->
                yes(item.owner?.let { footprint -> name in question.facts.componentClasses(footprint) } == true)
            }
        }
    }

    private fun String.pathParts(): List<String> = if (isEmpty()) emptyList() else split('/')

    /** The footprint an item is or is in. */
    private val PlacedItem.owner: Footprint? get() = (this as? FootprintItem)?.item ?: footprint

    private fun MutableMap<String, RuleFunction>.addNets() {
        add("fromTo") {
            fun missing(end: String) =
                "Missing '$end' pad argument (footprint reference designator followed by hyphen and pad number) to $it()."
            RuleFunction(2, listOf(missing("from"), missing("to")), others = OtherThings.NET) { question, item, (from, to) ->
                yes(item.key in question.memo.routes(from, to))
            }
        }
        add("isCoupledDiffPair") {
            RuleFunction(0, isAboutNets = true) { question, _, _ ->
                val net = question.a?.takeIf { item -> item.isOfNet }?.net
                val partner = net?.let { number -> PairName.of(question.facts.netName(number)) }?.partner
                val doesExist = question.kind?.asksForPartner == true && partner != null && question.facts.board.nets.find(partner) != null
                val other = question.b?.takeIf { item -> item.isOfNet }?.net
                yes(doesExist || (partner != null && other != null && question.facts.netName(other) == partner))
            }
        }
        add("inDiffPair") {
            RuleFunction(1, listOf("Missing diff-pair name argument to $it()."), isAboutNets = true) { question, item, (name) ->
                val pair = if (item.isOfNet) PairName.of(question.facts.netName(item.net)) else null
                val doesExist = pair != null && question.facts.board.nets.find(pair.partner) != null
                yes(
                    doesExist &&
                        (matchesWildcards(name, pair.base) || (pair.base.endsWith('_') && matchesWildcards(name, pair.base.dropLast(1)))),
                )
            }
        }
    }

    private fun MutableMap<String, RuleFunction>.addChainsAndClasses() {
        add("inNetChain") {
            RuleFunction(1, listOf("Missing net-chain name argument to $it()"), isAboutNets = true) { question, item, (name) ->
                yes(question.chain(item).let { chain -> chain.isNotEmpty() && matchesWildcards(name, chain) })
            }
        }
        add("hasNetChain") { RuleFunction(0, isAboutNets = true) { question, item, _ -> yes(question.chain(item).isNotEmpty()) } }
        add("inNetChainClass") {
            RuleFunction(1, listOf("Missing netclass name argument to $it()"), isAboutNets = true) { question, item, (name) ->
                val chainClass = question.facts.netClasses.chainClasses[question.chain(item)].orEmpty()
                yes(chainClass.isNotEmpty() && matchesWildcards(name, chainClass))
            }
        }
        add("hasNetclass") {
            RuleFunction(1, listOf("Missing netclass name argument to $it()."), isAboutNets = true) { question, item, (name) ->
                yes(item.isOfNet && question.facts.netClass(item.net).classes.any { own -> matchesWildcards(name, own.name) })
            }
        }
        add("hasExactNetclass") {
            RuleFunction(1, listOf("Missing netclass name argument to $it()."), isAboutNets = true) { question, item, (name) ->
                yes(item.isOfNet && question.facts.netClass(item.net).name == name)
            }
        }
    }

    private val PlacedItem.isOfNet: Boolean get() = item is dittotrace.board.NetItem

    private fun RuleQuestion.chain(item: PlacedItem): String =
        if (item.isOfNet) facts.board.nets.table.find(item.net)?.chain.orEmpty() else ""

    private fun MutableMap<String, RuleFunction>.addTexts() {
        val nothing = RuleValue.of("")
        add("getField") {
            RuleFunction(1, listOf("Missing field name argument to $it()."), nothing) { question, item, (name) ->
                val footprint = (item as? FootprintItem)?.item
                val ofVariant = footprint?.variants?.get(question.facts.variant)?.fields?.get(name)
                RuleValue.of(ofVariant ?: footprint?.field(name)?.value.orEmpty())
            }
        }
        add("customProperty") {
            RuleFunction(1, nothing = nothing) { _, item, (name) ->
                RuleValue.of(item.item.properties[name] ?: item.footprint?.properties?.get(name).orEmpty())
            }
        }
        add("hasCustomProperty") {
            RuleFunction(1) { _, item, (name) -> yes(name in item.item.properties || item.footprint?.properties?.contains(name) == true) }
        }
    }

    private val COURTYARDS = setOf(Selector.COURTYARD, Selector.FRONT_COURTYARD, Selector.BACK_COURTYARD)
    private const val FOOTPRINT = "footprint argument (A, B, or reference designator)"
    private const val AREA = "rule-area argument (A, B, or rule-area name)"
}

/** Whether [selector] fits a footprint: by its reference, by its library and name, or by a class as `${CLASS:name}`. */
internal fun RuleQuestion.fits(footprint: Footprint, selector: String): Boolean = when {
    selector.isEmpty() -> false
    selector.endsWith('}') && selector.startsWith(CLASS_SELECTOR, ignoreCase = true) ->
        selector.substring(CLASS_SELECTOR.length, selector.length - 1) in facts.componentClasses(footprint)
    matchesWildcards(selector, footprint.reference) -> true
    else -> ':' in selector && matchesWildcards(selector, footprint.source.toString())
}

internal const val CLASS_SELECTOR = "\${CLASS:"

/** Whether [test] holds for a footprint near [item] that [selector] fits, or for A or B itself. */
private inline fun RuleQuestion.anyFootprint(item: PlacedItem, selector: String, crossinline test: (FootprintItem) -> Boolean): Boolean {
    if (selector == "A") return (a as? FootprintItem)?.let(test) == true
    if (selector == "B") return (b as? FootprintItem)?.let(test) == true
    return facts.anyCourtyard(item.box) { fits(it.item, selector) && test(it) }
}

private fun PolygonSet.meets(item: PlacedItem, question: RuleQuestion): Boolean {
    if (polygons.isEmpty() || !box.intersects(item.box)) return false
    val shape = if (item is ZoneItem) item.outline else item.shape(question.layer)
    return shape != null && collides(shape, 0, null)
}

/** Whether [test] holds for an area that [selector] fits: A or B itself, one with that id, or those with that name. */
private inline fun RuleQuestion.anyArea(item: PlacedItem, selector: String, test: (ZoneItem) -> Boolean): Boolean {
    val areas = when {
        selector == "A" -> listOfNotNull(a as? ZoneItem)
        selector == "B" -> listOfNotNull(b as? ZoneItem)
        else -> Uuid.parse(selector)?.let { id -> facts.zones.filter { it.item.id == id } } ?: memo.areas(selector)
    }
    return areas.any { it.key != item.key && (it.parent == null || it.parent !== item) && it.box.intersects(item.box) && test(it) }
}

private fun RuleQuestion.meetsArea(item: PlacedItem, area: ZoneItem, isKeepout: Boolean): Boolean {
    // Text on the board is kept off solder mask and copper too, so an area for it counts on every layer of its side.
    val isWider = kind == ConstraintKind.SILK_CLEARANCE && (
        (Layer.FRONT_SILK in area.layers && layer.isFront) || (Layer.BACK_SILK in area.layers && layer.isBack)
        )
    val layers = if (isWider) area.layers + layer else area.layers
    val common = layers and item.layers
    if (common.isEmpty()) return false
    return if (layer ==
        Layer.UNDEFINED
    ) {
        common.any { meetsArea(item, area, layers, it, isKeepout) }
    } else {
        meetsArea(item, area, layers, layer, isKeepout)
    }
}

private fun RuleQuestion.meetsArea(item: PlacedItem, area: ZoneItem, areaLayers: LayerSet, layer: Layer, isKeepout: Boolean): Boolean {
    val outline = memo.shrunk(area)
    return when {
        isAboutHole && (item is PadItem || item is ViaItem) -> {
            val isThere = item is PadItem || (this.layer == Layer.UNDEFINED || this.layer in (areaLayers and item.layers))
            isThere && item.hole?.let { outline.meets(it) } == true
        }
        isAboutHole -> false
        item is FootprintItem -> meetsCourtyard(item, areaLayers, outline)
        item is ZoneItem && isKeepout ->
            memo.isFilled(item) &&
                item.item.fills[layer]?.polygons?.let { outline.meets(it) } == true
        item is ZoneItem -> outline.meets(item.outline)
        else -> layer in areaLayers && item.shape(layer)?.let { outline.meets(it) } == true
    }
}

private fun RuleQuestion.meetsCourtyard(item: FootprintItem, areaLayers: LayerSet, outline: RowIndex): Boolean {
    if (!item.form.frontCourtyard.isWhole || !item.form.backCourtyard.isWhole) {
        report("Footprint's courtyard is not a single, closed shape.")
        return false
    }
    fun meets(side: LayerSet, name: String, courtyard: PolygonSet): Boolean {
        if (!areaLayers.intersects(side)) return false
        val first = courtyard.polygons.firstOrNull()
        if (first == null) report("Footprint has no $name courtyard.")
        return first != null && outline.meets(first.outline)
    }
    return meets(LayerSet.FRONT, "front", item.form.frontCourtyard.area) || meets(LayerSet.BACK, "back", item.form.backCourtyard.area)
}

/** Whether nothing of [item] is outside of [area]. */
private fun RuleQuestion.isInArea(item: PlacedItem, area: ZoneItem): Boolean {
    val isOnOtherLayer = !area.layers.intersects(item.layers) || (layer.isOnBoard && layer in item.layers && layer !in area.layers)
    if (item !is FootprintItem && isOnOtherLayer) return false
    val covered = PolygonSet()
    when (item) {
        is ZoneItem -> covered.add(item.outline)
        is FootprintItem -> for (part in item.parts) {
            val isDrawn = part.item !is Pad && part.kind != ItemKind.SHAPE
            if (isDrawn) continue
            for (on in area.layers and part.layers) part.addTo(covered, on, 0, RuleMemo.ERROR, ErrorSide.OUTSIDE)
        }
        else -> item.addTo(covered, layer, 0, RuleMemo.ERROR, ErrorSide.OUTSIDE)
    }
    covered.forgetArcs()
    return covered.polygons.isNotEmpty() && covered.also { it.subtract(area.outline) }.polygons.isEmpty()
}
