package dittotrace.board.files

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardText
import dittotrace.board.Constraint
import dittotrace.board.ExtrudedModel
import dittotrace.board.FileModel
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintOverrides
import dittotrace.board.FootprintVariant
import dittotrace.board.Group
import dittotrace.board.ModelPlace
import dittotrace.board.Pad
import dittotrace.board.PartModel
import dittotrace.board.PartUnit
import dittotrace.board.ReferencePoint
import dittotrace.board.SchematicOrigin
import dittotrace.board.Vector
import dittotrace.board.Zone
import dittotrace.drawing.Color
import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.double
import dittotrace.files.embeddedFiles
import dittotrace.files.flagOr
import dittotrace.files.leave
import dittotrace.files.lists
import dittotrace.files.newId
import dittotrace.files.onlyAngle
import dittotrace.files.onlyDouble
import dittotrace.files.onlyFlag
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.onlyText
import dittotrace.files.open
import dittotrace.files.parts
import dittotrace.files.point
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.geometry.normalized180
import dittotrace.geometry.setPoint
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.Token

private val ATTRIBUTE_WORDS = ATTRIBUTES.entries.associate { Word.valueOf(it.value.uppercase()) to it.key }

/** Reads a footprint after its first word. */
internal fun KicadReader.footprint(frame: ReadFrame, comments: List<String> = emptyList()): Footprint = try {
    frame.footprint = Transform()
    FootprintReader(this, frame).read(comments)
} finally {
    frame.footprint = null
}

/** Reads the files embedded in a design, or passes over them where they cannot be read. */
internal fun KicadReader.embeddedFiles(plain: EmbeddedFiles): EmbeddedFiles {
    val outside = depth - 1
    return try {
        plain.copy(files = plain.files + embeddedFiles())
    } catch (e: SyntaxError) {
        warnings += e.message.orEmpty()
        leave(outside)
        plain
    }
}

/** How fields are written that the file does not name. */
private val UNSAID_FIELD = UNSAID_TEXT.copy(isKeptUpright = true)

private class FootprintReader(private val reader: KicadReader, private val frame: ReadFrame) {
    private val head = ItemHead(reader)
    private val name = reader.anyText()
    private var layer = Layer.FRONT_COPPER
    private var transform = Transform()
    private val fields = mutableListOf(
        plainField(FootprintField.REFERENCE, Layer.FRONT_SILK, true),
        plainField(FootprintField.VALUE, Layer.FRONT_FABRICATION, true),
        plainField(FootprintField.DATASHEET, Layer.FRONT_FABRICATION, false),
        plainField(FootprintField.DESCRIPTION, Layer.FRONT_FABRICATION, false),
    )
    private val pads = mutableListOf<Pad>()
    private val drawings = mutableListOf<BoardDrawing>()
    private val points = mutableListOf<ReferencePoint>()
    private val zones = mutableListOf<Zone>()
    private val groups = mutableListOf<Group>()
    private val constraints = mutableListOf<Constraint>()
    private var description = ""
    private var keywords = ""
    private var height = 0
    private var origin = SchematicOrigin()
    private var componentClasses = emptySet<String>()
    private var overrides = FootprintOverrides()
    private var mounting: Footprint.Mounting? = null
    private val attributes = mutableSetOf<Footprint.Attribute>()
    private var stackup: LayerSet? = null
    private var privateLayers = LayerSet.NONE
    private val netTies = mutableListOf<String>()
    private var sameNumbersAreJoined = false
    private val jumpers = mutableListOf<Set<String>>()
    private val variants = linkedMapOf<String, FootprintVariant>()
    private var embedded = EmbeddedFiles.NONE
    private val models = mutableListOf<PartModel>()
    private var isPlaced = false

    private fun plainField(name: String, layer: Layer, isVisible: Boolean) =
        FootprintField(name, BoardText(reader.newId(), StyledText("", UNSAID_FIELD), Point.ZERO, layer), isVisible)

    fun read(comments: List<String>): Footprint {
        reader.parts {
            val known = head.read(it) || mainPart(it) || originPart(it) || overridePart(it) || padSetPart(it) || itemPart(it)
            if (!known) reader.unexpected()
        }
        completeOld()
        val inside = known()
        return Footprint(
            head.id,
            LibraryId.parse(name) ?: LibraryId("", LibraryId.repaired(name)),
            layer,
            transform,
            fields,
            pads,
            drawings,
            points,
            zones,
            resolved(groups, inside),
            constraints,
            description,
            keywords,
            height,
            origin,
            componentClasses.toList(),
            overrides,
            mounting,
            attributes,
            stackup,
            privateLayers,
            netTies,
            sameNumbersAreJoined,
            jumpers,
            variants,
            embedded,
            models,
            comments,
            isPlaced,
            head.isLocked,
            head.properties,
        )
    }

    private fun known(): Set<Uuid> = buildSet {
        for (items in listOf(pads, drawings, points, zones, groups)) items.mapTo(this) { it.id }
        fields.mapTo(this) { it.text.id }
    }

    /** Says what older files left to be understood. */
    private fun completeOld() {
        if (reader.version < Versions.HOLES_SAID && mounting == null && attributes.none { it in SAID_AS_NUMBERS }) {
            mounting = Footprint.Mounting.THROUGH_HOLE
        }
        if (reader.version <= Versions.LAST_NET_TIE_KEYWORDS && keywords.startsWith("net tie") && pads.isNotEmpty()) {
            netTies += pads.joinToString(", ") { it.number }
        }
    }

    private fun mainPart(word: Word): Boolean {
        when (word) {
            Word.VERSION -> reader.takeVersion()
            Word.GENERATOR, Word.GENERATOR_VERSION -> reader.onlyText()
            Word.PLACED -> isPlaced = reader.flagOr(true)
            Word.LAYER -> layer = if (reader.onlyLayer(frame) == Layer.BACK_COPPER) Layer.BACK_COPPER else Layer.FRONT_COPPER
            Word.TEDIT, Word.AUTOPLACE_COST90, Word.AUTOPLACE_COST180 -> reader.skip()
            Word.AT -> {
                val at = reader.point()
                var angle = Angle.ZERO
                if (reader.next() == Token.NUMBER) {
                    angle = Angle(reader.currentDouble())
                    reader.next()
                }
                if (reader.token != Token.CLOSE) reader.unexpected()
                place(transform.copy(offset = at, rotation = angle))
            }
            Word.TRANSFORM -> place(readTransform())
            Word.DESCR -> description = onlyAnyText()
            Word.TAGS -> keywords = onlyAnyText()
            Word.HEIGHT -> height = reader.onlyLength()
            Word.PROPERTY -> readField()
            Word.ATTR -> readAttributes()
            Word.COMPONENT_CLASSES -> componentClasses = buildSet {
                reader.lists { if (it == Word.CLASS) add(onlyAnyText()) else reader.unexpected() }
            }
            Word.VARIANT -> readVariant()
            Word.EMBEDDED_FONTS -> embedded = embedded.copy(hasFonts = reader.onlyFlag())
            Word.EMBEDDED_FILES -> embedded = reader.embeddedFiles(embedded)
            Word.MODEL -> readModel()
            else -> return false
        }
        return true
    }

    private fun onlyAnyText() = reader.anyText().also { reader.close() }

    private fun place(transform: Transform) {
        this.transform = transform.copy(rotation = transform.rotation.normalized180())
        frame.footprint = this.transform
    }

    private fun readTransform(): Transform {
        var transform = Transform()
        fun scale() = reader.double().takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        reader.lists {
            transform = when (it) {
                Word.TRANSLATE -> transform.copy(offset = reader.onlyPoint())
                Word.ROTATE -> transform.copy(rotation = reader.onlyAngle())
                Word.SCALE -> transform.copy(scaleX = scale(), scaleY = scale()).also { reader.close() }
                else -> reader.unexpected()
            }
        }
        return transform
    }

    private fun originPart(word: Word): Boolean {
        when (word) {
            Word.PATH -> origin = origin.copy(path = UuidPath.parse(onlyAnyText()))
            Word.SHEETNAME -> origin = origin.copy(sheetName = reader.onlyText())
            Word.SHEETFILE -> origin = origin.copy(sheetFile = reader.onlyText())
            Word.UNITS -> {
                val units = mutableListOf<PartUnit>()
                reader.openLists { if (it == Word.UNIT) units += readUnit() else reader.skip() }
                if (units.isNotEmpty()) origin = origin.copy(units = units)
            }
            else -> return false
        }
        return true
    }

    private fun readUnit(): PartUnit {
        var name = ""
        val pins = mutableListOf<String>()
        reader.openLists {
            when (it) {
                Word.NAME -> name = onlyAnyText()
                Word.PINS -> texts(pins)
                else -> reader.skip()
            }
        }
        return PartUnit(name, pins)
    }

    private fun texts(target: MutableCollection<String>) {
        while (reader.next() != Token.CLOSE) target += reader.currentText()
    }

    private fun readField() {
        val name = reader.anyText()
        val value = reader.anyText()
        if (reader.version < Versions.FIELDS && readOldProperty(name, value)) return
        val at = fields.indexOfFirst { it.name == name }
        val isShown = reader.version >= Versions.FIELDS
        if (!isShown && at >= 0) {
            setValue(at, value)
            reader.close()
            return
        }
        val plain = fields.getOrNull(at)?.text?.layer ?: if (layer == Layer.BACK_COPPER) Layer.BACK_FABRICATION else Layer.FRONT_FABRICATION
        val parts = reader.textParts(value, frame, layer = plain)
        if (!isShown) {
            parts.content =
                parts.content.copy(format = parts.content.format.copy(isKeptUpright = false, isMirrored = layer == Layer.BACK_COPPER))
        }
        when {
            name == "ki_fp_filters" -> origin = origin.copy(filters = value)
            // The name of the footprint itself, which only symbols need to say.
            name == "Footprint" -> {}
            else -> {
                val field = FootprintField(name, parts.text(), parts.isVisible && (isShown || parts.isVisibilitySaid))
                if (at < 0) fields += field else fields[at] = field
            }
        }
    }

    private fun setValue(at: Int, value: String) {
        val text = fields[at].text
        fields[at] = fields[at].copy(text = text.copy(content = text.content.copy(text = value)))
    }

    /** Reads a property that meant something else before there were fields; false for any other. */
    private fun readOldProperty(name: String, value: String): Boolean {
        when (name) {
            "ki_keywords", "ki_locked" -> {}
            "ki_description" -> {
                setValue(fields.indexOfFirst { it.name == FootprintField.DESCRIPTION }, value)
            }
            "Sheetfile", "Sheet file" -> origin = origin.copy(sheetFile = value)
            "Sheetname", "Sheet name" -> origin = origin.copy(sheetName = value)
            else -> return false
        }
        reader.close()
        return true
    }

    private fun overridePart(word: Word): Boolean {
        when (word) {
            Word.SOLDER_MASK_MARGIN -> overrides = overrides.copy(maskMargin = reader.unlessZeroOnce(reader.onlyLength()))
            Word.SOLDER_PASTE_MARGIN -> overrides = overrides.copy(pasteMargin = reader.unlessZeroOnce(reader.onlyLength()))
            Word.SOLDER_PASTE_RATIO, Word.SOLDER_PASTE_MARGIN_RATIO ->
                overrides = overrides.copy(pasteMarginRatio = reader.unlessZeroOnce(reader.onlyDouble()))
            Word.CLEARANCE -> overrides = overrides.copy(clearance = reader.unlessZeroOnce(reader.onlyLength()))
            Word.ZONE_CONNECT -> overrides = overrides.copy(zoneJoin = reader.zoneJoin())
            // Spokes are up to the pads and zones.
            Word.THERMAL_WIDTH, Word.THERMAL_GAP -> reader.skip()
            else -> return false
        }
        return true
    }

    private fun padSetPart(word: Word): Boolean {
        when (word) {
            Word.STACKUP -> readStackup()
            Word.PRIVATE_LAYERS -> {
                privateLayers = LayerSet.NONE
                while (reader.next() != Token.CLOSE) privateLayers += frame.layer(reader.currentText())
                if (reader.version < Versions.FREE_PRIVATE_LAYERS) privateLayers = privateLayers - Layer.EDGE_CUTS - Layer.MARGIN
            }
            Word.NET_TIE_PAD_GROUPS -> texts(netTies)
            Word.DUPLICATE_PAD_NUMBERS_ARE_JUMPERS -> sameNumbersAreJoined = reader.onlyFlag()
            Word.JUMPER_PAD_GROUPS -> while (reader.next() != Token.CLOSE) {
                if (reader.token != Token.OPEN) reader.unexpected()
                val names = mutableSetOf<String>()
                texts(names)
                if (names.size > 1) jumpers += names
            }
            else -> return false
        }
        return true
    }

    private fun readStackup() {
        var layers = LayerSet.NONE
        reader.lists { if (it == Word.LAYER) layers += reader.onlyLayer(frame) else reader.unexpected() }
        val copper = layers.copper
        if (copper.size % 2 != 0 || copper != LayerSet.copper(copper.size)) reader.fail("a footprint cannot have these copper layers")
        if (layers.intersects(LayerSet.TECHNICAL)) reader.fail("only copper layers are said of a footprint")
        stackup = layers
    }

    private fun readAttributes() {
        while (reader.next() != Token.CLOSE) {
            when (val word = reader.word ?: reader.unexpected()) {
                Word.VIRTUAL -> attributes += setOf(Footprint.Attribute.NOT_IN_POSITION_FILES, Footprint.Attribute.NOT_IN_BOM)
                Word.THROUGH_HOLE -> mounting = Footprint.Mounting.THROUGH_HOLE
                Word.SMD -> mounting = Footprint.Mounting.SURFACE
                else -> attributes += ATTRIBUTE_WORDS[word] ?: reader.unexpected()
            }
        }
    }

    private fun readVariant() {
        var name = ""
        var variant = FootprintVariant()
        val values = linkedMapOf<String, String>()
        reader.parts {
            when (it) {
                Word.NAME -> name = reader.onlyText()
                Word.DNP -> variant = variant.copy(isNotFitted = reader.flagOr(true))
                Word.EXCLUDE_FROM_BOM -> variant = variant.copy(isNotInBom = reader.flagOr(true))
                Word.EXCLUDE_FROM_SIM -> variant = variant.copy(isNotInSimulation = reader.flagOr(true))
                Word.EXCLUDE_FROM_POS_FILES -> variant = variant.copy(isNotInPositionFiles = reader.flagOr(true))
                Word.FIELD -> {
                    var field = ""
                    var value = ""
                    reader.lists { part ->
                        when (part) {
                            Word.NAME -> field = reader.onlyText()
                            Word.VALUE -> value = reader.onlyText()
                            else -> reader.unexpected()
                        }
                    }
                    if (field.isNotEmpty()) values[field] = value
                }
                else -> reader.unexpected()
            }
        }
        if (name.isNotEmpty()) variants[name] = variant.copy(fields = values)
    }

    private fun itemPart(word: Word): Boolean {
        when (word) {
            Word.FP_TEXT -> readText()
            Word.FP_TEXT_BOX -> drawings += reader.textBox(frame)
            Word.PAD -> pads += reader.pad(frame)
            Word.ZONE -> reader.zone(frame)?.let { zones += if (reader.version < Versions.OWN_FRAMES) inFrame(it) else it }
            Word.GROUP -> groups += reader.group()
            Word.CONSTRAINT -> constraints += reader.constraint()
            Word.POINT -> points += reader.referencePoint(frame)
            else -> drawings += reader.drawing(word, frame) ?: return false
        }
        return true
    }

    /** The [zone] of an older file, whose outline is where it is on the board. */
    private fun inFrame(zone: Zone): Zone {
        if (transform == Transform()) return zone
        for (line in zone.outline?.contours.orEmpty()) line.undo()
        return zone
    }

    private fun Polyline.undo() {
        for (i in indices) setPoint(i, transform.undo(this[i]))
    }

    private fun readText() {
        val kind = reader.anyText()
        reader.next()
        val isLocked = reader.word == Word.LOCKED
        if (isLocked) reader.next()
        val parts = reader.textParts(withoutOldNames(reader.currentText()), frame, layer = Layer.FRONT_SILK)
        if (isLocked) parts.head.isLocked = true
        val text = parts.text()
        when (kind) {
            "reference" -> fields[0] = FootprintField(FootprintField.REFERENCE, text, parts.isVisible)
            "value" -> fields[1] = FootprintField(FootprintField.VALUE, text, parts.isVisible)
            "user" -> if (parts.isVisible) drawings += text else fields += FootprintField("Field${fields.size}", text, false)
            else -> reader.fail("an unknown kind of text")
        }
    }

    private fun readModel() {
        if (reader.next() != Token.OPEN) {
            models += fileModel(reader.currentText())
            return
        }
        reader.next()
        if (reader.word != Word.TYPE || reader.onlyText() != "extruded") reader.fail("an unknown kind of model")
        models += extrudedModel()
    }

    private fun vector(): Vector {
        reader.open(Word.XYZ)
        return Vector(reader.double(), reader.double(), reader.double()).also {
            reader.close()
            reader.close()
        }
    }

    /** Reads how a model is placed on top of [plain]; null where [word] is about something else. */
    private fun modelPlace(word: Word, plain: ModelPlace): ModelPlace? = when (word) {
        // The offset was in inches once.
        Word.AT -> plain.copy(offset = vector().let { Vector(it.x * INCH, it.y * INCH, it.z * INCH) })
        Word.OFFSET -> plain.copy(offset = vector())
        Word.SCALE -> plain.copy(scale = vector())
        Word.ROTATE -> plain.copy(rotation = vector())
        else -> null
    }

    private fun fileModel(path: String): FileModel {
        var model = FileModel(path)
        reader.parts {
            model = when (it) {
                Word.HIDE -> model.copy(isShown = !reader.flagOr(true))
                Word.OPACITY -> model.copy(opacity = reader.onlyDouble())
                else -> model.copy(place = modelPlace(it, model.place) ?: reader.unexpected())
            }
        }
        return model
    }

    private fun extrudedModel(): ExtrudedModel {
        val own = ItemHead(reader)
        var model = ExtrudedModel(own.id, 0)
        reader.parts {
            model = when (it) {
                Word.HIDE -> model.copy(isShown = !reader.flagOr(true))
                Word.OVERALL_HEIGHT -> model.copy(height = reader.onlyLength())
                Word.BODY_PCB_GAP -> model.copy(gap = reader.onlyLength())
                Word.LAYER -> model.copy(outline = modelOutline(reader.onlyText()))
                Word.MATERIAL -> {
                    val name = reader.onlyText().uppercase()
                    val material = ExtrudedModel.Material.entries.find { value -> value.name == name }
                    model.copy(material = material ?: ExtrudedModel.Material.PLASTIC)
                }
                Word.COLOR -> model.copy(color = modelColor())
                else -> if (own.read(it)) model else model.copy(place = modelPlace(it, model.place) ?: reader.unexpected())
            }
        }
        return model.copy(id = own.id)
    }

    private fun modelOutline(name: String): ExtrudedModel.Outline = when (name) {
        "auto" -> ExtrudedModel.Outline.Automatic
        "pad_bbox" -> ExtrudedModel.Outline.PadBox
        else -> Layer.ofFileName(name).let {
            if (it == Layer.UNDEFINED) ExtrudedModel.Outline.Automatic else ExtrudedModel.Outline.OnLayer(it)
        }
    }

    private fun modelColor(): Color {
        val color = if (reader.next() == Token.NUMBER) {
            Color(reader.currentDouble(), reader.double(), reader.double(), reader.double())
        } else {
            Color.UNSPECIFIED
        }
        reader.close()
        return color
    }

    private companion object {
        const val INCH = 25.4

        /** The attributes that older files kept in one number with how a part is soldered. */
        val SAID_AS_NUMBERS = Footprint.Attribute.entries - Footprint.Attribute.WITHOUT_COURTYARD - Footprint.Attribute.ALLOWS_MASK_BRIDGES
    }
}

/** The [groups] with only members that are [inside] too. An item is in the last group that names it, and no group in itself. */
internal fun resolved(groups: List<Group>, inside: Set<Uuid>): List<Group> {
    val owners = HashMap<Uuid, Int>()
    groups.forEachIndexed { i, group -> for (member in group.members) if (member in inside && member != group.id) owners[member] = i }
    openCircles(groups, owners)
    return groups.mapIndexed { i, group -> group.copy(members = group.members.distinct().filter { owners[it] == i }) }
}

/** Takes one group of each circle of groups that are in each other out of the group it is in. */
private fun openCircles(groups: List<Group>, owners: MutableMap<Uuid, Int>) {
    // The group from which each was met first, on the way from it outwards.
    val metFrom = IntArray(groups.size) { -1 }
    for (start in groups.indices) {
        var at = start
        while (metFrom[at] < 0) {
            metFrom[at] = start
            val outer = owners[groups[at].id] ?: break
            if (metFrom[outer] == start) owners.remove(groups[at].id)
            at = outer
        }
    }
}
