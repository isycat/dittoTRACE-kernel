package dittotrace.board.checks

/** What a check of a whole board looks at, one after the other. */
enum class CheckStage(val text: String) {
    CONNECTIONS("Connections"),
    ITEMS("Spacing, prints and masks"),
    NETS("Nets"),
    COPPER("Copper areas"),
    BOARD("The board as a whole"),
}
