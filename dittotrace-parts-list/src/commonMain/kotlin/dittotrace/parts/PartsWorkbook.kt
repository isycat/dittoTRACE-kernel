package dittotrace.parts

import dittotrace.packing.Zip
import dittotrace.packing.ZipEntry

/** The list as a workbook that spreadsheet programs open, the content of an `.xlsx` file. */
fun PartsList.workbook(format: PartsTextFormat = PartsTextFormat.COMMAS): ByteArray =
    Zip.write(workbookFiles(format).map { (path, text) -> ZipEntry(path, text.encodeToByteArray()) })

/** The files that make up a workbook of this list as spreadsheet programs read it, by their paths in its ZIP archive. */
internal fun PartsList.workbookFiles(format: PartsTextFormat): Map<String, String> = mapOf(
    "[Content_Types].xml" to HEAD + "<Types xmlns=\"$PACKAGE/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/xl/workbook.xml\" ContentType=\"$KIND.sheet.main+xml\"/>" +
        "<Override PartName=\"/xl/styles.xml\" ContentType=\"$KIND.styles+xml\"/>" +
        "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"$KIND.worksheet+xml\"/></Types>",
    "_rels/.rels" to relations("officeDocument" to "xl/workbook.xml"),
    "xl/workbook.xml" to HEAD + "<workbook xmlns=\"$MAIN\" xmlns:r=\"$RELATIONS\"><sheets>" +
        "<sheet name=\"Parts list\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
    "xl/_rels/workbook.xml.rels" to relations("worksheet" to "worksheets/sheet1.xml", "styles" to "styles.xml"),
    "xl/styles.xml" to STYLES,
    "xl/worksheets/sheet1.xml" to sheet(format),
)

private fun relations(vararg targets: Pair<String, String>): String = HEAD + targets.withIndex().joinToString(
    "",
    "<Relationships xmlns=\"$PACKAGE/relationships\">",
    "</Relationships>",
) { (i, target) -> "<Relationship Id=\"rId${i + 1}\" Type=\"$RELATIONS/${target.first}\" Target=\"${target.second}\"/>" }

private fun PartsList.sheet(format: PartsTextFormat): String {
    val rows = listOf(titles) + rows(format)
    val widths = titles.indices.map { column -> rows.maxOf { it[column].length }.coerceIn(LEAST_WIDTH, MOST_WIDTH) + 2 }
    val numbers = shown.map { it.name == PartsColumn.QUANTITY || it.name == PartsColumn.ITEM_NUMBER }
    return buildString {
        append(HEAD).append("<worksheet xmlns=\"$MAIN\">")
        // The titles stay in sight while the list is scrolled.
        append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" ")
        append("state=\"frozen\"/></sheetView></sheetViews>")
        if (widths.isNotEmpty()) {
            append("<cols>")
            widths.forEachIndexed { i, width -> append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$width\" customWidth=\"1\"/>") }
            append("</cols>")
        }
        append("<sheetData>")
        rows.forEachIndexed { row, texts ->
            append("<row r=\"${row + 1}\">")
            texts.forEachIndexed { column, text ->
                val place = "r=\"${columnName(column)}${row + 1}\""
                if (row > 0 && numbers[column]) {
                    append("<c $place><v>$text</v></c>")
                } else {
                    append("<c $place s=\"${if (row == 0) 1 else 2}\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    append(inXml(text)).append("</t></is></c>")
                }
            }
            append("</row>")
        }
        append("</sheetData>")
        if (widths.isNotEmpty()) append("<autoFilter ref=\"A1:${columnName(widths.lastIndex)}${rows.size}\"/>")
        append("</worksheet>")
    }
}

/** What a spreadsheet calls its columns: A to Z, then AA and on. */
private fun columnName(column: Int): String {
    val letter = ('A' + column % LETTERS).toString()
    return if (column < LETTERS) letter else columnName(column / LETTERS - 1) + letter
}

/** [text] with its markup signs written out and without the characters that XML cannot have. */
private fun inXml(text: String): String = buildString {
    for (c in text) {
        when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '\t' || c == '\n' || c in ' '..'\uFFFD' -> append(c)
        }
    }
}

private const val LETTERS = 26
private const val LEAST_WIDTH = 8
private const val MOST_WIDTH = 60
private const val HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006"
private const val RELATIONS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val KIND = "application/vnd.openxmlformats-officedocument.spreadsheetml"

/** Bold titles, and texts that wrap within their cells. */
private const val STYLES = HEAD + "<styleSheet xmlns=\"$MAIN\"><fonts count=\"2\">" +
    "<font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
    "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
    "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
    "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
    "<cellXfs count=\"3\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
    "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
    "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\">" +
    "<alignment vertical=\"top\" wrapText=\"1\"/></xf></cellXfs></styleSheet>"
