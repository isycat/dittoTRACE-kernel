package dittotrace.board.rules

/** Whether the user has a rule of this kind. */
fun RuleBook.hasUserRules(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit }

/** Whether a rule of the user asks where items are, so that parts of one item can be under different rules. */
fun RuleBook.readsPlaces(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit && it.condition?.readsPlaces == true } ||
    (kind == ConstraintKind.PAIR_GAP && readsPlaces(ConstraintKind.CLEARANCE))

/** Whether a rule of the user asks for more than the items it is about, so that other items can change the answer. */
fun RuleBook.readsOthers(kind: ConstraintKind): Boolean = clauses(kind).any {
    !it.rule.isImplicit && (it.condition?.readsOthers == true || it.constraint.assertion?.readsOthers == true)
} || (kind == ConstraintKind.PAIR_GAP && readsOthers(ConstraintKind.CLEARANCE))

/** Whether a rule of the user asks for more than the nets of items. */
fun RuleBook.readsItems(kind: ConstraintKind): Boolean = clauses(kind).any { !it.rule.isImplicit && it.condition?.readsOnlyNets == false }

/** The rule that asks for the most of this kind, of all or of those without a condition; null where none asks for more than 0. */
fun RuleBook.strictest(kind: ConstraintKind, onlyUnconditional: Boolean = false): Pair<Rule, Constraint>? = clauses(kind)
    .filter {
        (it.constraint.limits.least ?: 0) > 0 && (!onlyUnconditional || (it.condition == null && it.classNumber == RuleBook.NO_CLASS))
    }
    .maxByOrNull { it.constraint.limits.least ?: 0 }
    ?.let { it.rule to it.constraint }

/** The most that rules of a kind want; 0 where none wants more. */
fun RuleBook.widest(kind: ConstraintKind): Int = clauses(kind).maxOfOrNull { it.constraint.limits.wanted ?: 0 }?.coerceAtLeast(0) ?: 0

/** The least values that rules of a kind ask for, each once. */
fun RuleBook.leastValues(kind: ConstraintKind): Set<Int> = clauses(kind).mapTo(HashSet()) { it.constraint.limits.least ?: 0 }
