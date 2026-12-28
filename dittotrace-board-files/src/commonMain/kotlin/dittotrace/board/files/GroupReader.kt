package dittotrace.board.files

import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyId
import dittotrace.files.anyText
import dittotrace.files.currentName
import dittotrace.files.int
import dittotrace.files.lists
import dittotrace.files.newId
import dittotrace.files.onlyDouble
import dittotrace.files.onlyFlag
import dittotrace.files.onlyInt
import dittotrace.files.onlyPoint
import dittotrace.files.onlyText
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.syntax.Token
import dittotrace.syntax.int

private fun KicadReader.memberIds(): List<Uuid> = buildList {
    while (next() != Token.CLOSE) add(Uuid.parse(currentText()) ?: newId())
}

internal fun KicadReader.group(): Group {
    val head = ItemHead(this)
    var name = ""
    var members = emptyList<Uuid>()
    var source: LibraryId? = null
    while (next() != Token.CLOSE) {
        if (token != Token.OPEN) {
            if (word == Word.LOCKED) head.isLocked = true else name = currentName()
            continue
        }
        next()
        when (word) {
            Word.ID -> head.read(Word.UUID)
            Word.LIB_ID -> {
                source = LibraryId.parse(anyText().replace("{slash}", "/")) ?: fail("this cannot name something in a library")
                close()
            }
            Word.MEMBERS -> members = memberIds()
            Word.LOCKED -> head.isLocked = onlyFlag()
            else -> if (!head.read(word ?: unexpected())) unexpected()
        }
    }
    return Group(head.id, name, members, source, head.isLocked, head.properties)
}

internal fun KicadReader.generator(frame: ReadFrame): Generator {
    val head = ItemHead(this)
    var generator = Generator(head.id, "", "", Layer.FRONT_COPPER, emptyMap())
    val values = linkedMapOf<String, Generator.Value>()
    openLists { word ->
        val name = currentText()
        when (word) {
            Word.ID -> head.read(Word.UUID)
            Word.UUID, Word.TSTAMP, Word.CUSTOM_PROPERTY -> head.read(word)
            Word.LOCKED -> head.isLocked = onlyFlag()
            Word.TYPE -> generator = generator.copy(type = onlyText())
            Word.NAME -> generator = generator.copy(name = onlyText())
            Word.LAYER -> generator = generator.copy(layer = onlyLayer(frame))
            Word.MEMBERS -> generator = generator.copy(members = memberIds())
            Word.TEMPLATES -> generator = generator.copy(templates = templates(frame))
            else -> values.getOrPut(name) { generatorValue() }
        }
    }
    return generator.copy(id = head.id, values = values, isLocked = head.isLocked, properties = head.properties)
}

private fun KicadReader.templates(frame: ReadFrame): List<Generator.Template> = buildList {
    lists {
        if (it != Word.TEMPLATE) unexpected()
        var name = ""
        lists { part ->
            when (part) {
                Word.NAME -> {
                    name = anyText()
                    close()
                }
                Word.VIA -> add(Generator.Template(name, via(frame)))
                else -> unexpected()
            }
        }
    }
}

private fun KicadReader.generatorValue(): Generator.Value {
    next()
    val value = when (token) {
        Token.NUMBER -> Generator.Number(currentDouble())
        Token.STRING -> Generator.Text(currentText())
        Token.OPEN -> {
            next()
            when (word) {
                Word.XY -> Generator.Place(onlyPoint())
                Word.PTS -> Generator.Path(outline().also { it.isClosed = false })
                Word.CELLS -> Generator.Cells(
                    buildList {
                        lists { if (it == Word.IJ) add(Point(int(), onlyInt())) else unexpected() }
                    },
                )
                else -> unexpected()
            }
        }
        else -> when (word) {
            Word.YES -> Generator.Flag(true)
            Word.NO -> Generator.Flag(false)
            else -> unexpected()
        }
    }
    close()
    return value
}

private val KINDS = Constraint.Kind.entries.associateBy { it.name.lowercase() }

private val ANCHORS = Constraint.Anchor.entries.associateBy { it.name.lowercase() }

/** The index of a corner that a file does not name. No item has such a corner. */
private const val NO_CORNER = -1

internal fun KicadReader.constraint(): Constraint {
    val head = ItemHead(this)
    var kind: Constraint.Kind? = null
    val members = mutableListOf<Constraint.Member>()
    var value: Double? = null
    var isDriving = true
    lists {
        when (it) {
            Word.TYPE -> kind = KINDS[onlyText()] ?: fail("an unknown constraint")
            Word.MEMBERS -> lists { part ->
                if (part != Word.MEMBER) unexpected()
                val id = anyId()
                val anchor = ANCHORS[anyText()] ?: fail("an unknown part of an item")
                var index = if (anchor == Constraint.Anchor.VERTEX) NO_CORNER else 0
                if (next() != Token.CLOSE) {
                    if (anchor != Constraint.Anchor.VERTEX) unexpected()
                    index = currentInt()
                    close()
                }
                members += Constraint.Member(id, anchor, index)
            }
            Word.VALUE -> value = onlyDouble()
            Word.DRIVING -> isDriving = onlyFlag()
            else -> if (!head.read(it)) unexpected()
        }
    }
    val known = kind ?: fail("a constraint has a type")
    val inUnits = if (known.hasLength) value?.let { it * UNITS_PER_MILLIMETRE } else value
    return Constraint(head.id, known, members, inUnits, isDriving, head.properties)
}
