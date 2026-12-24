package dittotrace.schematic.connectivity

/** What is known of a group of parts, and the name it has among the others. */
internal class NetState(val isBus: Boolean, val best: Claim?, val netClasses: List<String>, val claimedName: String?) {
    /** What the name was made of, for the group that this one goes on from. [weight] is how much of it is in this one. */
    class Earlier(val bucket: String?, val number: Int, val weight: Int)

    /** The parts of nets that go through this bus; the first [memberCount] are those of the name it has. */
    var slots: List<Part> = emptyList()
    var memberCount: Int = 0

    /** The slot that names this net. */
    var nameSlot: Part? = null

    /** The name before [number] is added to it, and what all names have in common that must differ by numbers. */
    var baseName: String? = null
    var bucket: String? = null
    var number: Int = 0
    var name: String? = null
    var id: Int = -1
    var earlier: Earlier? = null

    /** The slot that names the net and the names of its bus, which are what the net's own name is made of. */
    fun chooseName(group: PartGroup) {
        baseName = claimedName
        nameSlot = null
        if (best != null && best.source == NameSource.BUS_MEMBER) {
            val slot = group.parts.filter { it.slot?.claim?.isAsGoodAs(best) == true }.minWithOrNull(BY_BUS_NUMBER) ?: return
            nameSlot = slot
            val bus = checkNotNull(slot.bus).state
            val schema = checkNotNull(bus.best?.bus)
            if (!schema.isVector) {
                val prefix = if (schema.isNamedGroup) "${schema.numberedName(bus.number)}." else ""
                baseName = checkNotNull(slot.slot).let { it.claim.path + prefix + it.nameInBus }
            }
        }
        bucket = baseName
    }

    fun nameWith(number: Int): String {
        val base = checkNotNull(baseName)
        val bus = best?.bus ?: return if (number == 0) base else "${base}_$number"
        return best.path + bus.numbered(best.name, number)
    }

    companion object {
        private fun Claim.isAsGoodAs(best: Claim) = source == best.source && depth == best.depth && fullName == best.fullName

        private fun busNumber(part: Part): Int =
            checkNotNull(part.bus).state.let { if (it.best?.bus?.isNamedGroup == true) it.number else 0 }

        private val BY_BUS_NUMBER = Comparator<Part> { a, b ->
            busNumber(a).compareTo(busNumber(b)).let { if (it != 0) it else checkNotNull(a.slot).compareTo(checkNotNull(b.slot)) }
        }

        fun ofBus(group: PartGroup): Pair<NetState, BusBinding> {
            val binding = BusBinding.of(group.parts.mapNotNull { it.subnet })
            val state = NetState(true, binding.best, binding.netClasses, binding.best?.fullName)
            state.baseName = state.claimedName
            // The members of vectors go by their order, so two of one name are told apart whatever their ranges are.
            state.bucket = binding.best?.let { best -> best.bus?.let { if (it.isVector) "${best.path}${it.name}[]" else best.fullName } }
            return state to binding
        }

        fun ofNet(group: PartGroup): NetState {
            val outranked = Claim.outranked(group.parts.mapNotNull { it.subnet })
            val claims = group.parts.mapNotNull { it.slot?.claim ?: it.subnet?.claims?.firstOrNull() }
            val best = claims.filter {
                it.name !in outranked || !it.source.isGlobal
            }.ifEmpty { claims }.maxWithOrNull(Claim::compareStrength)
            val classes = group.parts.flatMap { it.slot?.netClasses ?: it.subnet?.netClasses.orEmpty() }
            val isAlone = best?.source == NameSource.PIN &&
                (group.parts.sumOf { it.subnet?.partPinCount ?: 0 } < 2 || group.parts.any { it.subnet?.hasNoConnect == true })
            val name = best?.let { if (isAlone) it.nameAlone else it.fullName }
            return NetState(false, best, classes.distinct().sortedWith(::compareNames), name)
        }
    }
}
