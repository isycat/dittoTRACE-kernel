package dittotrace.files

/**
 * The versions of KiCad whose files can be written: footprints for all, and boards and schematics from KiCad 10 on. Each version
 * also opens the files of those before it. [generator] is how the files name it.
 */
enum class KicadFormat(val generator: String) {
    KICAD_9("9.0"),
    KICAD_10("10.0"),
    KICAD_11("11.0"),
}
