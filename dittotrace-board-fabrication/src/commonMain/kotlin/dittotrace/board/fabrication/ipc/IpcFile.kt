package dittotrace.board.fabrication.ipc

import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardOutline
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign

/** One file in the IPC-2581 format with all that the [options] ask for. They must have no [problem]. */
fun ipc2581File(
    book: RuleBook,
    options: IpcOptions,
    stamp: ExportStamp,
    progress: Progress = Progress.NONE,
    stop: StopSign = StopSign.NEVER,
): ExportedFile {
    val problem = options.problem
    require(problem == null) { "These options make no file: $problem" }
    val desk = IpcDesk(book, options, stamp)
    val root = IpcFile(desk).root(Stages(progress, STAGES), stop)
    return ExportedFile(book.facts.view.texts.project.name + ".xml", document(root, desk.measure))
}

/** About how long the parts of the board, its layers, and all the rest take. */
private val STAGES = listOf(2, 6, 1)

private class IpcFile(private val desk: IpcDesk) {
    private val options = desk.options
    private val plan = desk.plan
    private val stack = IpcStack(desk)
    private val shapes = IpcShapes(desk)
    private val netNames = IpcNetNames(desk)
    private val names = IpcPartNames(desk)
    private val packages = IpcPackages(desk, shapes)
    private val parts = IpcParts(desk, packages, names)
    private val pads = IpcPads(desk, shapes)
    private val header = IpcNode("CadHeader").set("units", desk.measure.unit)

    fun root(stages: Stages, stop: StopSign): IpcNode {
        val letter = if (options.isRevisionB) "B" else "C"
        val schema = if (options.isRevisionB) "B1" else "C"
        val root = IpcNode("IPC-2581").set("revision", letter).set("xmlns", FORMAT)
            .set("xmlns:xsi", "http://www.w3.org/2001/XMLSchema-instance").set("xmlns:xsd", "http://www.w3.org/2001/XMLSchema")
            .set("xsi:schemaLocation", "$FORMAT $FORMAT/IPC-2581$schema.xsd")
        // Names are given in this order, so that boards without surprises get those that other programs give.
        if (plan.hasBoard) desk.boardName(BOARD)
        val colors = stack.colors()
        val content = root.add("Content", "roleRef" to "Owner")
        val logistics = root.add("LogisticHeader")
        logistics.add("Role", "id" to "Owner", "roleFunction" to "SENDER")
        val enterprise = logistics.add("Enterprise", "id" to "UNKNOWN", "code" to "NONE")
        logistics.add("Person", "name" to "UNKNOWN", "enterpriseRef" to "UNKNOWN", "roleRef" to "Owner")
        root.add(history())
        stack.addSpecs(header)
        val data = data(stages, stop)
        val hasBoard = plan.hasBoard && data.children.any { it.name == LAYER }
        stages.begin(2)
        val bill = if (IpcSection.PARTS_LIST in plan) IpcBill(desk, parts, packages, names) else null
        val list = bill?.parts(hasBoard)?.let(root::add)
        val design = root.add("Ecad", "name" to "Design").also { it.add(header) }
        if (hasBoard) design.add(data)
        val vendors = bill?.vendors(logistics, enterprise)?.let(root::add)
        addMode(content, sectionKey(root))
        if (hasBoard) {
            content.add("StepRef", "name" to desk.boardName(BOARD))
            for (layer in data.children) if (layer.name == LAYER) content.add("LayerRef", "name" to layer["name"].orEmpty())
        }
        list?.let { content.add("BomRef", "name" to it["name"].orEmpty()) }
        vendors?.let { content.add("AvlRef", "name" to it["name"].orEmpty()) }
        content.children += dictionaries(colors)
        stages.end()
        return root
    }

    private fun addMode(content: IpcNode, key: String) {
        val mode = content.add("FunctionMode", "mode" to options.purpose.word)
        if (options.isRevisionB) mode.set("level", if (options.purpose == IpcPurpose.CHOSEN) "1" else "3")
        mode.set("sectionKey", key)
    }

    private fun dictionaries(colors: IpcNode): List<IpcNode> {
        if (options.isRevisionB) return listOf(shapes.standard, shapes.special, shapes.lines, colors)
        val fills = IpcNode("DictionaryFillDesc").set("units", desk.measure.unit)
        return listOf(colors, shapes.lines, fills, shapes.standard, shapes.special)
    }

    private fun history(): IpcNode {
        val stamp = desk.stamp
        val software = "${stamp.vendor} ${stamp.application}"
        val record = IpcNode("HistoryRecord").set("number", "1").set("origination", stamp.time).set("software", software)
            .set("lastChange", stamp.time)
        val revision = record.add("FileRevision", "fileRevisionId" to "1", "comment" to "NO COMMENT", "label" to "NO LABEL")
        revision.add("SoftwarePackage", "name" to stamp.application, "revision" to stamp.version, "vendor" to stamp.vendor)
            .add("Certification", "certificationStatus" to "SELFTEST")
        return record
    }

    private fun data(stages: Stages, stop: StopSign): IpcNode {
        val data = IpcNode("CadData")
        stack.addLayers(data)
        val holes = IpcHoles(desk, pads, shapes, netNames)
        holes.addLayers(data)
        stack.addStackup(data)
        val step = data.add("Step", "name" to desk.boardName(BOARD))
        if (!options.isRevisionB) step.set("type", "BOARD")
        if (plan.linksDrawings) {
            step.add("NonstandardAttribute", "name" to "FOOTPRINT_COUNT", "type" to "INTEGER", "value" to desk.footprints.size.toString())
        }
        val start = step.children.size
        step.add("Datum", "x" to "0.0", "y" to "0.0")
        if (IpcSection.PROFILE in plan) addProfile(step)
        stages.begin(0, desk.footprints.size)
        for (part in desk.footprints) {
            stop.check()
            packages.of(part)
            stages.step()
        }
        step.children += packages.nodes
        if (IpcSection.COMPONENTS in plan) parts.addComponents(step)
        val nets = IpcNets(desk, shapes, netNames, names)
        if (IpcSection.LOGICAL_NETS in plan) nets.addLogical(step)
        if (IpcSection.PHYSICAL_NETS in plan) nets.addPhysical(step)
        val features = IpcFeatures(desk, shapes, pads, netNames, names)
        val layers = desk.board.layers.enabled.filter { it in plan }
        stages.begin(1, layers.size)
        for (layer in layers) {
            stop.check()
            features.addLayer(step, layer)
            stages.step()
        }
        holes.addFeatures(step, header)
        holes.addTreatments(step)
        step.children.addAll(start, pads.stacks)
        return data
    }

    private fun addProfile(step: IpcNode) {
        val area = BoardOutline.of(desk.board).area.polygons.firstOrNull() ?: return
        val profile = step.add("Profile")
        profile.add("Polygon").add(IpcPath(area.outline))
        for (hole in area.holes) profile.add("Cutout").add(IpcPath(hole))
    }

    private companion object {
        const val FORMAT = "http://webstds.ipc.org/2581"
        const val BOARD = "BOARD"
        const val LAYER = "Layer"
    }
}

/** The letters of all that is in the file. */
private fun sectionKey(root: IpcNode): String {
    val found = HashSet<IpcSection>()
    fun look(node: IpcNode) {
        val section = SECTIONS[node.name] ?: if (node.name == "Layer") sectionOfLayer(node) else null
        if (section != null) found += section
        node.children.forEach(::look)
    }
    look(root)
    return found.sorted().joinToString("") { it.letter.toString() }
}

private val SECTIONS = mapOf(
    "Bom" to IpcSection.PARTS_LIST,
    "PadStackDef" to IpcSection.PAD_STACKS,
    "Package" to IpcSection.PACKAGES,
    "Component" to IpcSection.COMPONENTS,
    "Stackup" to IpcSection.STACKUP,
    "Profile" to IpcSection.PROFILE,
    "LogicalNet" to IpcSection.LOGICAL_NETS,
    "PhyNetGroup" to IpcSection.PHYSICAL_NETS,
)

private fun sectionOfLayer(layer: IpcNode): IpcSection? = when (layer["layerFunction"]) {
    "CONDUCTOR" -> if (layer["side"] == "INTERNAL") IpcSection.INNER_COPPER else IpcSection.OUTER_COPPER
    else -> LAYER_SECTIONS[layer["layerFunction"]]
}

private val LAYER_SECTIONS = mapOf(
    "SOLDERMASK" to IpcSection.SOLDER_MASK,
    "SOLDERPASTE" to IpcSection.SOLDER_PASTE,
    "SILKSCREEN" to IpcSection.SILKSCREEN,
    "DRILL" to IpcSection.HOLES,
    "ROUT" to IpcSection.HOLES,
    "DOCUMENT" to IpcSection.DOCUMENTATION,
    "COURTYARD" to IpcSection.DOCUMENTATION,
    "ASSEMBLY" to IpcSection.COMPONENTS,
    "BOARD_OUTLINE" to IpcSection.DOCUMENTATION,
    "DIELCORE" to IpcSection.DIELECTRICS,
    "DIELPREG" to IpcSection.DIELECTRICS,
    "GLUE" to IpcSection.OTHER_LAYERS,
    "HOLEFILL" to IpcSection.OTHER_LAYERS,
    "COATINGCOND" to IpcSection.OTHER_LAYERS,
    "COATINGNONCOND" to IpcSection.OTHER_LAYERS,
)
