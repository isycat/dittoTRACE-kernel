package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardLayers
import dittotrace.board.BoardSetup
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Tolerance
import dittotrace.board.ViaFinish
import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.carriedFiles
import dittotrace.drawing.format.only
import dittotrace.drawing.format.paper
import dittotrace.drawing.format.titleBlock
import dittotrace.drawing.format.values
import dittotrace.geometry.Point
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode

/** Reads what a board says of itself as a whole, key by key. Files that it names are on the shelf [files]. */
internal class HeadReader(private val files: FileShelf) {
    var layers = BoardLayers(LayerSet.NONE)
        private set
    var setup = BoardSetup()
        private set
    private var stack = Stackup(emptyList())
    private var paper = Paper(Paper.Size.A4)
    private var titleBlock = TitleBlock.NONE
    private var variables = emptyMap<String, String>()
    private var variants = emptyMap<String, String>()
    private var embedded = EmbeddedFiles.NONE
    private var hasOldTeardrops = false

    /** A board with all of this, and nothing on it. */
    fun board(): Board = Board(
        layers = layers,
        setup = if (stack.layers.isEmpty()) setup else setup.copy(stackup = stack),
        paper = paper,
        titleBlock = titleBlock,
        variables = variables,
        variants = variants,
        embedded = embedded,
        hasOldTeardrops = hasOldTeardrops,
    )

    /** Reads [entry] if [key] is one of these. */
    fun read(key: String, entry: YamlNode): Boolean {
        when (key) {
            "format" -> if (entry.text() != "dittotrace") entry.fail("This is no file of dittoTRACE")
            "version" -> if (entry.only { whole() } > VERSION) entry.fail("A newer dittoTRACE made this file, and this one can't read it")
            "kind" -> if (entry.text() != "board") entry.fail("This file is no board")
            "paper" -> paper = entry.paper()
            "title block" -> titleBlock = entry.titleBlock()
            "text variables" -> variables = entry.map { it.text() }
            "variants" -> variants = entry.map { it.text() }
            "old teardrops" -> hasOldTeardrops = entry.flag()
            "carries fonts" -> embedded = embedded.copy(hasFonts = entry.flag())
            "files" -> embedded = embedded.copy(files = entry.carriedFiles(files))
            else -> return readLayers(key, entry) || readSetup(key, entry)
        }
        return true
    }

    private fun readLayers(key: String, entry: YamlNode): Boolean {
        when (key) {
            "layers" -> layers = layers.copy(enabled = entry.layers())
            "layer names" -> layers = layers.copy(names = entry.byLayer { it.text() })
            "layer uses" -> layers = layers.copy(uses = entry.byLayer { it.oneOf(USES) })
            "stack" -> stack = stack.copy(layers = readStack(entry))
            "finish" -> stack = stack.copy(finish = entry.text())
            "edge connector" -> stack = stack.copy(edgeConnector = entry.oneOf(EDGE_CONNECTORS))
            "plated edges" -> stack = stack.copy(hasEdgePlating = entry.flag())
            "fixed insulation" -> stack = stack.copy(hasDielectricConstraints = entry.flag())
            else -> return false
        }
        return true
    }

    private fun readStack(node: YamlNode): List<StackLayer> {
        val types = Stackup.usual(layers.enabled).layers.associate { it.layer to it.typeName }
        val line = LineValues(SheetForm)
        var count = 0
        return node.list { item ->
            val entries = Entries(item)
            val name = entries.need("layer")
            val layer = if (name.text() == INSULATION) Layer.UNDEFINED else name.layer()
            val kind = StackLayer.kindOf(layer) ?: name.fail("Nothing is made of the layer '${name.text()}'")
            if (kind == StackLayer.Kind.DIELECTRIC) count++
            val type = entries.take("type")?.text() ?: types[layer].takeIf { layer != Layer.UNDEFINED }.orEmpty()
            val first = sheet(entries, line, StackLayer.usualSheet(kind))
            val more = entries.take("more sheets")?.list { sheet ->
                val others = Entries(sheet)
                sheet(others, line, StackSheet()).also { others.finish() }
            }
            entries.finish()
            StackLayer(kind, type, listOf(first) + more.orEmpty(), layer, maxOf(1, count))
        }
    }

    private fun sheet(entries: Entries, line: LineValues, usual: StackSheet): StackSheet {
        entries.values("sheet", line)
        return StackSheet(
            line[SheetForm.thickness] ?: usual.thickness,
            entries.take("material")?.text() ?: usual.material,
            entries.take("color")?.text() ?: usual.color,
            SheetForm.isLocked in line,
            line[SheetForm.epsilon] ?: usual.epsilon,
            line[SheetForm.lossTangent] ?: usual.lossTangent,
            line[SheetForm.frequency] ?: usual.frequency,
            line[SheetForm.model] ?: usual.model,
        )
    }

    private fun readSetup(key: String, entry: YamlNode): Boolean {
        setup = when (key) {
            "thickness" -> setup.copy(thickness = entry.only { length() })
            "mask" -> entry.values(LineValues(MaskForm)).let {
                setup.copy(
                    maskExpansion = it[MaskForm.expansion] ?: 0,
                    minMaskWidth = it[MaskForm.minWidth] ?: 0,
                    allowsMaskBridges = MaskForm.allowsBridges in it,
                )
            }
            "paste" -> entry.values(LineValues(PasteForm)).let {
                setup.copy(pasteMargin = it[PasteForm.margin] ?: 0, pasteMarginRatio = it[PasteForm.ratio] ?: 0.0)
            }
            "vias" -> setup.copy(vias = viaFinish(entry))
            "drill origin" -> setup.copy(origin = entry.only { point() })
            "grid origin" -> setup.copy(gridOrigin = entry.only { point() })
            HATCH_STARTS -> setup.copy(hatchOffsets = entry.byLayer { it.only<Point> { point() } })
            "drill marks" -> setup.copy(drillSymbols = drillMarks(entry))
            "kicad plotting" -> setup.copy(plotting = entry.map { it.text() })
            else -> return false
        }
        return true
    }

    private fun viaFinish(entry: YamlNode): ViaFinish {
        val values = entry.values(LineValues(ViaFinishForm))
        val (frontMask, backMask) = values[ViaFinishForm.masks] ?: (true to true)
        val (frontCover, backCover) = values[ViaFinishForm.covers] ?: (false to false)
        val (frontPlug, backPlug) = values[ViaFinishForm.plugs] ?: (false to false)
        return ViaFinish(
            frontMask != false,
            backMask != false,
            frontCover == true,
            backCover == true,
            frontPlug == true,
            backPlug == true,
            ViaFinishForm.isCapped in values,
            ViaFinishForm.isFilled in values,
        )
    }

    private fun drillMarks(node: YamlNode): DrillSymbols {
        val usual = DrillSymbols()
        val entries = Entries(node)
        val line = entries.values("look", LineValues(DrillMarkForm))
        val marks = DrillSymbols(
            entries.text("name"),
            entries.take("alike in")?.let { keys ->
                keys.texts().map {
                    GROUP_KEYS[it] ?: keys.fail("Holes can't be alike in '$it'. It can be ${GROUP_KEYS.keys.joinToString()}")
                }
            }?.toSet() ?: usual.groupedBy,
            line[DrillMarkForm.policy] ?: usual.policy,
            line[DrillMarkForm.size] ?: usual.size,
            line[DrillMarkForm.lineWidth] ?: usual.lineWidth,
            DrillMarkForm.changesMarks !in line,
            line[DrillMarkForm.platedTolerance]?.tolerance(),
            line[DrillMarkForm.unplatedTolerance]?.tolerance(),
            entries.take("tolerances")?.list(::holeTolerance).orEmpty().toMap(),
            entries.take("marks")?.list(::mark).orEmpty().toMap(),
        )
        entries.finish()
        return marks
    }

    private fun Pair<Int, Int>.tolerance() = Tolerance(first, second)

    private fun holeTolerance(node: YamlNode): Pair<DrillSymbols.SizeKey, Tolerance> {
        val form = HOLE_TOLERANCES.find { node.line().startsWith(it.start) } ?: HOLE_TOLERANCES.first()
        val values = node.values(LineValues(form))
        val tolerance = Tolerance(checkNotNull(values[form.plus]), checkNotNull(values[form.minus]))
        return DrillSymbols.SizeKey(form.isPlated, checkNotNull(values[form.diameter])) to tolerance
    }

    private fun mark(node: YamlNode): Pair<String, DrillMark> {
        val entries = Entries(node)
        val key = entries.need("mark").text()
        val shape = entries.take("shape")?.only { whole().toInt() }
        val letter = entries.take("letter")?.text()
        val sign = when {
            shape != null -> DrillMark.Shape(shape)
            letter != null -> DrillMark.Letter(letter)
            else -> DrillMark.SizeText.also { entries.take("size as text") }
        }
        return (key to DrillMark(sign, entries.text("description"))).also { entries.finish() }
    }

    private companion object {
        /** The newest version of the format that this reads. */
        const val VERSION = 1

        val USES = BoardLayers.Use.entries.associateBy { it.name.lowercase() }
        val EDGE_CONNECTORS = Stackup.EdgeConnector.entries.associateBy { it.name.lowercase() }
        val GROUP_KEYS = DrillSymbols.GroupKey.entries.associateBy { it.name.lowercase().replace('_', ' ') }
    }
}

/** What one of [words] stands for, which the text of this node has to be. */
internal fun <T> YamlNode.oneOf(words: Map<String, T>): T =
    words[text()] ?: fail("'${text()}' is not understood here. It can be ${words.keys.joinToString()}")

internal fun YamlNode.layer(): Layer = LayerWords.find(text()) ?: fail("'${text()}' is no layer")

/** What [read] reads for each layer. */
internal fun <T> YamlNode.byLayer(read: (YamlNode) -> T): Map<Layer, T> = LinkedHashMap<Layer, T>().also { all ->
    entries { key, node -> all[LayerWords.find(key) ?: node.fail("'$key' is no layer")] = read(node) }
}
