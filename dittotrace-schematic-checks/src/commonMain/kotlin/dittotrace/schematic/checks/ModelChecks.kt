package dittotrace.schematic.checks

/** Checks that the simulation model of each symbol can be read, but for symbols that are left out of simulation. */
internal fun SheetScope.checkModels() {
    val models = design.models ?: return
    if (!findings.isOn(Check.SIMULATION_MODEL)) return
    for (symbol in symbols) {
        if (design.reference(symbol).startsWith('#') || design.areas.attributes(symbol).isExcludedFromSimulation) continue
        val problems = mutableListOf<String>()
        models.model(symbol, problems)
        if (problems.isEmpty()) continue
        report(Check.SIMULATION_MODEL, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, problems.joinToString("\n"))
    }
}
