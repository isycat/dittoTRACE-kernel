package dittotrace.board

import dittotrace.model.Uuid

/** This item with other ids: [idOf] says what takes the place of its own, of those of its parts, and of those it names. */
fun BoardItem.renewed(idOf: (Uuid) -> Uuid): BoardItem = when (this) {
    is BoardDrawing -> renewed(idOf)
    is TrackSegment -> copy(id = idOf(id))
    is TrackArc -> copy(id = idOf(id))
    is Via -> copy(id = idOf(id))
    is Pad -> copy(id = idOf(id))
    is Zone -> renewed(idOf)
    is ReferencePoint -> copy(id = idOf(id))
    is Group -> copy(id = idOf(id), members = members.map(idOf))
    is Generator -> copy(id = idOf(id), members = members.map(idOf))
    is Constraint -> copy(id = idOf(id), members = members.renewed(idOf))
    is Footprint -> renewed(idOf)
}

/** Zones that are linked to each other stay so where [idOf] names their link the same for all of them. */
fun Zone.renewed(idOf: (Uuid) -> Uuid): Zone {
    val repetition = rule?.repetition ?: return copy(id = idOf(id))
    val renewed = RuleArea.Repetition(idOf(repetition.link), repetition.options.run { copy(anchor = anchor?.let(idOf)) })
    return copy(id = idOf(id), rule = rule.copy(repetition = renewed))
}

fun BoardDrawing.renewed(idOf: (Uuid) -> Uuid): BoardDrawing = when (this) {
    is BoardShape -> copy(id = idOf(id))
    is BoardText -> copy(id = idOf(id))
    is BoardTextBox -> copy(id = idOf(id))
    is BoardTable -> copy(id = idOf(id), body = body.renewed(idOf))
    is GeneratedTable -> copy(id = idOf(id), body = body.renewed(idOf))
    is BoardPicture -> copy(id = idOf(id))
    is Barcode -> copy(id = idOf(id))
    is AlignmentTarget -> copy(id = idOf(id))
    is LocalGrid -> copy(id = idOf(id))
    is Dimension -> copy(id = idOf(id), text = text.copy(id = idOf(text.id)))
    is DrillMap -> copy(id = idOf(id))
}

private fun TableBody.renewed(idOf: (Uuid) -> Uuid): TableBody =
    copy(cells = cells.map { it.copy(box = it.box.copy(id = idOf(it.box.id))) })

fun Footprint.renewed(idOf: (Uuid) -> Uuid): Footprint = copy(
    id = idOf(id),
    fields = fields.map { it.copy(text = it.text.copy(id = idOf(it.text.id))) },
    pads = pads.map { it.copy(id = idOf(it.id)) },
    drawings = drawings.map { it.renewed(idOf) },
    points = points.map { it.copy(id = idOf(it.id)) },
    zones = zones.map { it.renewed(idOf) },
    groups = groups.map { it.copy(id = idOf(it.id), members = it.members.map(idOf)) },
    constraints = constraints.map { constraint ->
        constraint.copy(id = idOf(constraint.id), members = constraint.members.renewed(idOf))
    },
    models = models.map { if (it is ExtrudedModel) it.copy(id = idOf(it.id)) else it },
)

private fun List<Constraint.Member>.renewed(idOf: (Uuid) -> Uuid) = map {
    if (it.id ==
        Constraint.ORIGIN
    ) {
        it
    } else {
        it.copy(id = idOf(it.id))
    }
}
