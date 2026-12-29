package dittotrace.netlist

import dittotrace.drawing.TitleBlock
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Attributes
import dittotrace.schematic.NetChain
import dittotrace.schematic.PinType

/** A field or a property: its name, and its text with the variables in it filled in. */
data class NamedText(val name: String, val text: String)

/** One of the sheets a schematic shows. [path] leads to it from the sheet at the top, which it leaves out. */
data class SheetHead(val number: Int, val name: String, val path: UuidPath, val file: String, val title: TitleBlock)

/** What is other for a part in a variant of the design. */
data class PartVariant(
    val name: String,
    val attributes: Attributes,

    /** The symbol that takes the place of the part's own. */
    val symbol: LibraryId?,

    /** The fields that read otherwise. */
    val fields: List<NamedText>,
)

/** A unit of a part, with the numbers of its pins from left to right and from the top down. */
data class PartUnit(val name: String, val pins: List<String>)

/** A part of the design. What its units say differently is taken from the first of them that says anything. */
data class NetlistPart(
    val reference: String,
    val value: String,
    val footprint: String,
    val datasheet: String,
    val description: String,

    /** The fields of all its units but those of fixed names. */
    val fields: List<NamedText>,
    val source: LibraryId,
    val sourceDescription: String,

    /** The fields of its first unit and of the sheet that one is on. */
    val properties: List<NamedText>,
    val sheetProperties: List<NamedText>,
    val attributes: Attributes,
    val variants: List<PartVariant>,
    val keywords: String,
    val footprintFilters: List<String>,
    val joinsPinsOfOneNumber: Boolean,
    val joinedPins: List<Set<String>>,

    /** The sheet it is on, by name and by the ids that lead there from the sheet at the top. */
    val sheetName: String,
    val sheet: UuidPath,
    val classes: List<String>,

    /** The symbol that stands for it, and those of its other units on the same sheet. */
    val id: Uuid,
    val otherIds: List<Uuid>,
    val units: List<PartUnit>,
)

/** Parts and groups that are kept together, by the paths to them. */
data class NetlistGroup(val name: String, val id: UuidPath, val source: LibraryId?, val members: List<UuidPath>)

data class LibraryPartPin(val number: String, val name: String, val type: PinType)

/** What the library says about a kind of part. */
data class LibraryPart(
    val id: LibraryId,
    val description: String,
    val datasheet: String,
    val footprintFilters: List<String>,
    val fields: List<NamedText>,
    val pins: List<LibraryPartPin>,
)

/**
 * A pad that a net reaches. [function] is the name of its pin, and empty where the pin has none. In a netlist for a board [symbol]
 * is the path to the symbol of the pin, as several parts can have one reference while a schematic is worked on.
 */
data class NetNode(
    val reference: String,
    val pad: String,
    val function: String,
    val type: PinType,
    val isUnconnected: Boolean,
    val symbol: UuidPath? = null,
)

/** A net between parts. Its [code] tells it from the others of one netlist. */
data class NetlistNet(val code: Int, val name: String, val netClass: String, val nodes: List<NetNode>)

/** A chain of nets that a signal goes through, with the class that the project puts it in. */
data class NetlistChain(val chain: NetChain, val chainClass: String)

/** The parts of a design and what connects them. */
data class Netlist(
    val use: NetlistUse,
    val variables: Map<String, String>,
    val sheets: List<SheetHead>,
    val parts: List<NetlistPart>,
    val groups: List<NetlistGroup>,

    /** The variants of the design, with what is said of each. */
    val variants: Map<String, String>,
    val libraryParts: List<LibraryPart>,
    val nets: List<NetlistNet>,
    val chains: List<NetlistChain>,
)
