package dittotrace.board.fabrication.ipc

/** What a file in the IPC-2581 format can hold, with the letter that the format gives each part. */
enum class IpcSection(internal val letter: Char, private val rules: String) {
    PAD_STACKS('K', "ONNOONN"),
    PARTS_LIST('B', "OYOOYYN"),
    PACKAGES('C', "ONNNYYO"),
    COMPONENTS('A', "ONNNYYN"),
    STACKUP('S', "ONYYNNN"),
    PROFILE('U', "ONOYYYY"),
    SOLDER_MASK('M', "ONNYNNO"),
    SOLDER_PASTE('P', "ONNNONY"),
    SILKSCREEN('L', "ONNYYYO"),
    HOLES('R', "ONOYYYO"),
    DOCUMENTATION('D', "ONOOOOO"),
    OUTER_COPPER('O', "ONYYYYO"),
    INNER_COPPER('I', "ONYYNNN"),
    DIELECTRICS('E', "ONOONNN"),
    OTHER_LAYERS('F', "ONOONNN"),
    LOGICAL_NETS('G', "ONNOOON"),
    PHYSICAL_NETS('Y', "ONNYOYN"),
    ;

    internal fun isNeededFor(purpose: IpcPurpose) = rules[purpose.ordinal] == 'Y'

    internal fun isAllowedFor(purpose: IpcPurpose) = rules[purpose.ordinal] != 'N'
}

/** Whom a file in the IPC-2581 format is for, which decides what it has to hold and what it may. */
enum class IpcPurpose(internal val word: String, internal val usual: Set<IpcSection> = emptySet()) {
    /** What the options ask for. */
    CHOSEN("USERDEF", IpcSection.entries.toSet() - IpcSection.LOGICAL_NETS - IpcSection.PHYSICAL_NETS),
    PARTS_LIST("BOM"),
    STACKUP("STACKUP", setOf(IpcSection.DIELECTRICS)),
    FABRICATION("FABRICATION", setOf(IpcSection.PAD_STACKS, IpcSection.DIELECTRICS, IpcSection.OTHER_LAYERS)),
    ASSEMBLY("ASSEMBLY", setOf(IpcSection.PAD_STACKS, IpcSection.SOLDER_PASTE)),
    TEST("TEST"),
    STENCIL("STENCIL"),
}

/** The names of the fields of parts that say where to buy them. An empty one is not used. */
data class IpcPartFields(
    /** The number that the parts list gives a part. Without one it is made of footprint and value. */
    val number: String = "",
    val manufacturer: String = "",
    val manufacturerNumber: String = "",
    /** The distributor itself, and not a field. */
    val distributor: String = "",
    val distributorNumber: String = "",
)

/** How a file in the IPC-2581 format is made. */
data class IpcOptions(
    val purpose: IpcPurpose = IpcPurpose.CHOSEN,
    /** What the file holds beside what its purpose needs. Null for what is usual. */
    val sections: Set<IpcSection>? = null,
    /** Whether the file is in revision B of the format, and not in C. */
    val isRevisionB: Boolean = false,
    val isMetric: Boolean = true,
    val decimals: Int = 6,
    /** Whether nets are only numbered, so that the file does not tell what they are for. */
    val hidesNetNames: Boolean = false,
    /** Whether the references of parts are left out or only numbered. */
    val hidesReferences: Boolean = false,
    val partFields: IpcPartFields = IpcPartFields(),
    /** The revision of the parts list. Where it is empty, that of the board. */
    val listRevision: String = "",
)

/** What keeps a file with these options from being made. */
enum class IpcProblem { NOTHING_CHOSEN, COMPONENTS_WITHOUT_OUTER_COPPER, PHYSICAL_NETS_WITHOUT_OUTER_COPPER, COMPONENTS_WITHOUT_PACKAGES }

/** What the options leave of a file once all that depends on something else is settled. */
internal class IpcPlan(options: IpcOptions) {
    private val purpose = options.purpose
    private val sections = IpcSection.entries
        .filterTo(HashSet()) { it.isNeededFor(purpose) || (it.isAllowedFor(purpose) && it in (options.sections ?: purpose.usual)) }

    operator fun contains(section: IpcSection): Boolean = section in sections

    private val isRevisionC = !options.isRevisionB
    private val hasPartsList = IpcSection.PARTS_LIST in sections
    private val hasComponents = IpcSection.COMPONENTS in sections

    val hasBoard: Boolean = sections.any { it != IpcSection.PARTS_LIST }

    /** Whether components say their references. Revision C has them only beside a parts list. */
    val namesComponents: Boolean = !isRevisionC || (hasPartsList && !options.hidesReferences)

    /** Whether what is drawn says of which component it is. */
    val linksDrawings: Boolean = hasComponents && !options.hidesReferences && (!isRevisionC || hasPartsList)

    /** Whether pins say of which component they are. */
    val linksPins: Boolean = namesComponents && if (isRevisionC) hasPartsList else hasComponents
    val linksPackages: Boolean = !isRevisionC || IpcSection.PACKAGES in sections
    val linksPadStacks: Boolean = IpcSection.PAD_STACKS in sections
    val listsReferences: Boolean = isRevisionC || hasComponents
    val listsPackages: Boolean = IpcSection.PACKAGES in sections
    val listsLayers: Boolean = IpcSection.OUTER_COPPER in sections

    val problem: IpcProblem? = when {
        sections.isEmpty() -> IpcProblem.NOTHING_CHOSEN
        hasComponents && !listsLayers -> IpcProblem.COMPONENTS_WITHOUT_OUTER_COPPER
        IpcSection.PHYSICAL_NETS in sections && !listsLayers -> IpcProblem.PHYSICAL_NETS_WITHOUT_OUTER_COPPER
        !isRevisionC && hasComponents && !listsPackages -> IpcProblem.COMPONENTS_WITHOUT_PACKAGES
        else -> null
    }
}

/** What keeps a file with these options from being made, or null where nothing does. */
val IpcOptions.problem: IpcProblem? get() = IpcPlan(this).problem
