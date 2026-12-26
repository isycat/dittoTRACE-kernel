package dittotrace.pdf

import dittotrace.geometry.Box
import dittotrace.model.Bytes

/** What a PDF file says of itself. [time] has its zone, as `2026-01-31T12:00:00+01:00`. */
data class PdfFacts(
    val title: String,
    val time: String,
    /** The program that drew the pages. */
    val creator: String,
    val author: String = "",
    val subject: String = "",
)

/** A line in the list beside the pages. A click on it shows [page], and there what is in [area]. */
class PdfBookmark(val title: String, val page: PdfPage?, val area: Box? = null, val children: List<PdfBookmark> = emptyList())

/** The file with these [pages] and [bookmarks]. The same pages always come to the same bytes. */
fun pdfFile(facts: PdfFacts, pages: List<PdfPage>, bookmarks: List<PdfBookmark> = emptyList()): ByteArray =
    PdfAssembly(facts, pages).file(bookmarks)

private class PdfAssembly(private val facts: PdfFacts, private val pages: List<PdfPage>) {
    private val objects = PdfObjects()
    private val tree = objects.reserve()
    private val numbers = pages.associateWith { objects.reserve() }
    private val pictures = HashMap<Bytes, Int?>()

    fun file(bookmarks: List<PdfBookmark>): ByteArray {
        for (page in pages) put(page)
        objects.put(tree, "<< /Type /Pages /Kids [${numbers.values.joinToString(" ") { "$it 0 R" }}] /Count ${pages.size} >>")
        val outline = if (bookmarks.isEmpty()) "" else "/PageMode /UseOutlines /Outlines ${outline(bookmarks)} 0 R "
        val catalog = objects.add("<< /Type /Catalog /Pages $tree 0 R $outline/PageLayout /SinglePage >>")
        return objects.file(catalog, objects.add(info()))
    }

    private fun info(): String {
        val texts = listOf("Title" to facts.title, "Author" to facts.author, "Subject" to facts.subject, "Creator" to facts.creator)
            .filter { it.second.isNotEmpty() }.joinToString(" ") { (name, text) -> "/$name ${pdfText(text)}" }
        return "<< $texts /Producer ${pdfText(facts.creator)} /CreationDate (${pdfTime(facts.time)}) >>"
    }

    private fun put(page: PdfPage) {
        val content = objects.addStream("", page.content())
        val fonts = page.words.fonts.mapIndexed { i, font -> "/T$i ${add(font)} 0 R" }
        val images = page.pictures.mapIndexedNotNull { i, bytes -> pictures.getOrPut(bytes) { objects.add(bytes) }?.let { "/P$i $it 0 R" } }
        val states = page.opacities.mapIndexed { i, opacity ->
            pdfNumber(opacity).let { "/A$i << /Type /ExtGState /CA $it /ca $it >>" }
        }
        val resources = listOf("Font" to fonts, "XObject" to images, "ExtGState" to states).filter { it.second.isNotEmpty() }
            .joinToString(" ") { (name, entries) -> "/$name << ${entries.joinToString(" ")} >>" }
        val links = page.links.mapNotNull(::link)
        val notes = if (links.isEmpty()) "" else " /Annots [${links.joinToString(" ") { "$it 0 R" }}]"
        objects.put(
            numbers.getValue(page),
            "<< /Type /Page /Parent $tree 0 R /MediaBox [0 0 ${pdfNumber(page.width)} ${pdfNumber(page.height)}] " +
                "/Resources << $resources >> /Contents $content 0 R$notes >>",
        )
    }

    private fun link(link: PdfPage.Link): Int? {
        val action = when (val target = link.target) {
            is PdfTarget.Web -> "/A << /S /URI /URI ${pdfText(target.address)} >>"
            is PdfTarget.Page -> "/Dest [${numbers[target.page] ?: return null} 0 R /Fit]"
        }
        return objects.add("<< /Type /Annot /Subtype /Link /Rect [${link.area}] /Border [0 0 0] $action >>")
    }

    private fun add(font: HiddenFont): Int {
        val empty = objects.addStream("", HiddenFont.GLYPH.encodeToByteArray())
        val map = objects.addStream("", font.unicodeMap().encodeToByteArray())
        return objects.add(font.description(empty, map))
    }

    private fun outline(bookmarks: List<PdfBookmark>): Int {
        val number = objects.reserve()
        val (first, last) = putAll(bookmarks, number)
        objects.put(number, "<< /Type /Outlines /First $first 0 R /Last $last 0 R /Count ${bookmarks.size} >>")
        return number
    }

    /** Puts in all of [bookmarks], which are below the one numbered [parent], and gives the first and the last. */
    private fun putAll(bookmarks: List<PdfBookmark>, parent: Int): Pair<Int, Int> {
        val own = bookmarks.map { objects.reserve() }
        bookmarks.forEachIndexed { i, bookmark ->
            val parts = mutableListOf("/Title ${pdfText(bookmark.title)} /Parent $parent 0 R")
            own.getOrNull(i - 1)?.let { parts += "/Prev $it 0 R" }
            own.getOrNull(i + 1)?.let { parts += "/Next $it 0 R" }
            place(bookmark)?.let { parts += "/Dest $it" }
            if (bookmark.children.isNotEmpty()) {
                val (first, last) = putAll(bookmark.children, own[i])
                parts += "/First $first 0 R /Last $last 0 R /Count -${bookmark.children.size}"
            }
            objects.put(own[i], "<< ${parts.joinToString(" ")} >>")
        }
        return own.first() to own.last()
    }

    private fun place(bookmark: PdfBookmark): String? {
        val page = bookmark.page ?: return null
        val number = numbers[page] ?: return null
        return if (bookmark.area == null) "[$number 0 R /Fit]" else "[$number 0 R /FitR ${page.placed(bookmark.area)}]"
    }
}
