package dittotrace.board.rules

import dittotrace.board.Board
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.BoxTree
import dittotrace.model.Layer

/** A constraint of one rule, with what tells soonest that it does not hold. */
internal class Clause(val rule: Rule, val constraint: Constraint, val classNumber: Int, val area: ZoneItem?) {
    val condition: RuleCondition? = rule.condition
}

/** The clauses of a kind that hold on a layer. */
internal class Clauses(all: Array<Clause>, kind: ConstraintKind) {
    /** Whether the answer is the same for all items of the same nets. */
    val areAboutNets: Boolean = kind != ConstraintKind.DISALLOW && kind != ConstraintKind.ASSERTION &&
        kind != ConstraintKind.HOLE_TO_HOLE && all.all { it.condition?.readsOnlyNets != false }
    val setLeast = all.any { it.constraint.limits.least != null }
    val setWanted = all.any { it.constraint.limits.wanted != null }
    val setMost = all.any { it.constraint.limits.most != null }

    /** Keepout areas are looked up by where they are. They come before all rules that can win over them. */
    val areas: List<Clause> = all.filter { it.area != null }
    val areaTree: BoxTree? = if (areas.isEmpty()) null else BoxTree.of(areas.map { checkNotNull(it.area).box })
    val others: Array<Clause> = if (areas.isEmpty()) all else all.filter { it.area == null }.toTypedArray()
}

/**
 * All rules of a board: those that follow from its settings, net classes and areas, and then those of the user, which win. It does
 * not change and can serve many threads, each through a [Judge] of its own.
 */
class RuleBook(val facts: BoardFacts, val settings: RuleSettings = RuleSettings(), val userRules: List<Rule> = emptyList()) {
    private val classNumbers: Map<String, Int> = facts.netClassSums.withIndex().associate { (i, sum) -> sum.name to i }

    private val byKind: Map<ConstraintKind, List<Clause>>

    init {
        val all = ImplicitRules(facts, settings).all() + userRules.map(::SourcedRule)
        byKind = all.flatMap { sourced ->
            sourced.rule.constraints.map {
                Clause(sourced.rule, it, sourced.netClass?.let(classNumbers::getValue) ?: NO_CLASS, sourced.area)
            }
        }.groupBy { it.constraint.kind }
    }

    /** The same rules for [board], a later state of this one. */
    fun after(board: Board): RuleBook = RuleBook(facts.after(board), settings, userRules)

    val rules: List<Rule> get() = byKind.values.flatten().map { it.rule }.distinct()

    internal fun classNumber(net: Int): Int = classNumbers.getValue(facts.netClass(net).name)

    internal fun clauses(kind: ConstraintKind): List<Clause> = byKind[kind].orEmpty()

    /** The clauses of a [kind] that can hold on [layer]. */
    internal fun clauses(kind: ConstraintKind, layer: Layer): Clauses {
        val enabled = facts.board.layers.enabled
        val all = clauses(kind).filter { clause ->
            val layers = clause.rule.layers
            layers.intersects(enabled) && (!layer.isOnBoard || layer in layers)
        }
        return Clauses(all.toTypedArray(), kind)
    }

    fun has(kind: ConstraintKind): Boolean = clauses(kind).isNotEmpty()

    /** Whether the user has a rule of this kind. */
    fun hasUserRules(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit }

    /** Whether a rule of the user asks where items are, so that parts of one item can be under different rules. */
    fun readsPlaces(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit && it.condition?.readsPlaces == true } ||
        (kind == ConstraintKind.PAIR_GAP && readsPlaces(ConstraintKind.CLEARANCE))

    /** Whether a rule of the user asks for more than the items it is about, so that other items can change the answer. */
    fun readsOthers(kind: ConstraintKind): Boolean = clauses(kind).any {
        !it.rule.isImplicit && (it.condition?.readsOthers == true || it.constraint.assertion?.readsOthers == true)
    } || (kind == ConstraintKind.PAIR_GAP && readsOthers(ConstraintKind.CLEARANCE))

    /** Whether a rule of the user asks for more than the nets of items. */
    fun readsItems(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit && it.condition?.readsOnlyNets == false }

    /** The rule that asks for the most of this kind, of all or of those without a condition; null where none asks for more than 0. */
    fun strictest(kind: ConstraintKind, onlyUnconditional: Boolean = false): Pair<Rule, Constraint>? = clauses(kind)
        .filter { (it.constraint.limits.least ?: 0) > 0 && (!onlyUnconditional || (it.condition == null && it.classNumber == NO_CLASS)) }
        .maxByOrNull { it.constraint.limits.least ?: 0 }
        ?.let { it.rule to it.constraint }

    /** The most that rules of a kind want; 0 where none wants more. */
    fun widest(kind: ConstraintKind): Int = clauses(kind).maxOfOrNull { it.constraint.limits.wanted ?: 0 }?.coerceAtLeast(0) ?: 0

    /** The least values that rules of a kind ask for, each once. */
    fun leastValues(kind: ConstraintKind): Set<Int> = clauses(kind).mapTo(HashSet()) { it.constraint.limits.least ?: 0 }

    internal companion object {
        const val NO_CLASS = -1
    }
}
