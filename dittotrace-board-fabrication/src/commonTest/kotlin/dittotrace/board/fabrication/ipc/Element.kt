package dittotrace.board.fabrication.ipc

import kotlin.test.assertEquals

/** An element read back from a file. */
internal class Element(val name: String, private val attributes: Map<String, String>) {
    val children = ArrayList<Element>()

    /** All elements in this one, at any depth, in the order of the file. */
    val all: List<Element> get() = children.flatMap { listOf(it) + it.all }

    operator fun get(attribute: String): String = attributes[attribute].orEmpty()

    fun has(attribute: String): Boolean = attribute in attributes

    fun number(attribute: String): Double = attributes.getValue(attribute).toDouble()

    fun all(name: String): List<Element> = all.filter { it.name == name }

    fun child(name: String): Element = checkNotNull(find(name)) { "no $name in ${this.name}" }

    fun find(name: String): Element? = children.find { it.name == name }

    fun named(name: String, id: String): Element = all(name).single { it["name"] == id || it["id"] == id }
}

private val TAG = Regex("""<(/?)([\w-]+)((?:\s+[\w:-]+="[^"<]*")*)\s*(/?)>""")
private val ATTRIBUTE = Regex("""([\w:-]+)="([^"]*)"""")
private val ENTITY = Regex("""&(#x)?(\w+);""")
private val ENTITIES = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"")

/** Reads the file with [text], which has nothing between its tags but spaces, and fails if it is not well formed. */
internal fun readElements(text: String): Element {
    val body = text.substringAfter("?>")
    assertEquals("", TAG.replace(body, "").trim())
    val open = arrayListOf(Element("", emptyMap()))
    for (tag in TAG.findAll(body)) {
        val (end, name, attributes, isEmpty) = tag.destructured
        if (end.isNotEmpty()) {
            assertEquals(name, open.removeLast().name)
            continue
        }
        val found = ATTRIBUTE.findAll(attributes).map { it.groupValues[1] to plain(it.groupValues[2]) }.toList()
        assertEquals(found.size, found.toMap().size, "an attribute twice in $tag")
        val element = Element(name, found.toMap())
        open.last().children += element
        if (isEmpty.isEmpty()) open += element
    }
    return open.single().children.single()
}

private fun plain(text: String) = ENTITY.replace(text) {
    val (code, name) = it.destructured
    if (code.isEmpty()) ENTITIES.getValue(name) else name.toInt(radix = 16).toChar().toString()
}
