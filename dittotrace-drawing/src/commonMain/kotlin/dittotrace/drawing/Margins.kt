package dittotrace.drawing

/** How far a text stays in from the sides of its box. */
data class Margins(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    constructor(all: Int) : this(all, all, all, all)
}
