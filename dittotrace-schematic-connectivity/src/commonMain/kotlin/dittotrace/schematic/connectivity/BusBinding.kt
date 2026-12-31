package dittotrace.schematic.connectivity

/** The bus that a group of parts makes: the claim that names it, and the ways of nets through it. */
internal class BusBinding(val best: Claim?, val netClasses: List<String>, val slots: List<BusSlot>, val memberCount: Int) {
    private class Source(val place: NetPlace, val claim: Claim, val namesSubnet: Boolean)

    private class Draft(val id: SlotId, val claim: Claim, val nameInBus: String) {
        val keys = HashSet<NetKey>()
        val looseKeys = HashSet<NetKey>()
    }

    companion object {
        fun of(subnets: List<Subnet>): BusBinding {
            val netClasses = subnets.flatMap { it.netClasses }.distinct().sortedWith(::compareNames)
            val sources = subnets.flatMap { subnet ->
                subnet.claims.mapIndexedNotNull { i, claim -> if (claim.bus == null) null else Source(subnet.place, claim, i == 0) }
            }
            val outranked = Claim.outranked(subnets)
            val names = sources.filter { it.claim.name !in outranked || !it.claim.source.isGlobal }.ifEmpty { sources }
            val best = names.getOrNull(Claim.strongest(names) { it.claim }) ?: return BusBinding(null, netClasses, emptyList(), 0)
            val drafts = drafts(best, sources)
            val slots = drafts.map {
                BusSlot(it.id, it.claim, it.nameInBus, it.keys.sorted(), it.looseKeys.sorted(), netClasses)
            }
            return BusBinding(best.claim, netClasses, slots, best.claim.members.size)
        }

        private val Claim.members get() = bus?.members.orEmpty()

        /** The members of the [best] bus, and after them those that only another name of the bus has. */
        private fun drafts(best: Source, sources: List<Source>): List<Draft> {
            val drafts = best.claim.members.indices.mapTo(mutableListOf()) { draft(best.claim, it, best.claim) }
            val answers = answers(sources)
            for (source in sources) {
                val claim = source.claim
                val isSheetPin = claim.source == NameSource.SHEET_PIN
                val answer = claim.inside?.takeIf { isSheetPin }?.let { answers[it to claim.name] }
                // The pin of a sheet names nets outside of it only where nothing better names the bus there.
                val givesNames = !isSheetPin || source.namesSubnet
                if (!givesNames && answer == null) continue
                val places = checkNotNull(claim.bus).membersIn(checkNotNull(best.claim.bus))
                places.forEachIndexed { from, to ->
                    val name = claim.members[from].name
                    val draft = if (to >= 0) drafts[to] else draft(answer ?: claim, from, claim).also { drafts += it }
                    val key = NetKey(NetKey.Scope.SHEET, source.place, name)
                    if (givesNames) (if (isSheetPin) draft.looseKeys else draft.keys) += key
                    if (to < 0 && answer != null) draft.keys += NetKey(NetKey.Scope.SHEET, answer.item.place, name)
                }
            }
            return drafts
        }

        /** The best of the labels that answer sheet pins, by the sheet and their name. */
        private fun answers(sources: List<Source>): Map<Pair<NetPlace, String>, Claim> {
            val answers = HashMap<Pair<NetPlace, String>, Claim>()
            for (source in sources) {
                if (source.claim.source != NameSource.HIERARCHICAL_LABEL) continue
                val place = source.place to source.claim.name
                if (answers[place].let { it == null || source.claim.compareStrength(it) > 0 }) answers[place] = source.claim
            }
            return answers
        }

        /** Member [index] of [source], with the name that [owner] gives it. */
        private fun draft(owner: Claim, index: Int, source: Claim): Draft {
            val member = owner.members[index]
            val claim = Claim(NameSource.BUS_MEMBER, owner.item, owner.path, member.name, depth = owner.depth)
            return Draft(SlotId(source.item, index), claim, member.nameInBus)
        }
    }
}
