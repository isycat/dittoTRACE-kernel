package dittotrace.board.fabrication.ipc

import dittotrace.board.fabrication.STAMP
import dittotrace.board.fabrication.kicadBook
import dittotrace.board.rules.RuleBook
import dittotrace.testkit.kicadFile
import org.xml.sax.SAXException
import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.Schema
import javax.xml.validation.SchemaFactory
import kotlin.test.Test
import kotlin.test.assertFails

/** Whether files are as the published schemas of the format want them. Only the JVM has what reads those. */
class IpcSchemaTest {
    private fun check(book: RuleBook, options: IpcOptions, more: String = "") {
        val file = ipc2581File(book, options, STAMP).content
        try {
            val schema = if (options.isRevisionB) OLDER else NEWER
            schema.newValidator().validate(StreamSource(ByteArrayInputStream(file)))
        } catch (problem: SAXException) {
            throw AssertionError("$more $options: ${problem.message}", problem)
        }
    }

    private fun checkBoth(path: String, options: IpcOptions = IpcOptions()) {
        val book = kicadBook(path)
        for (isRevisionB in listOf(false, true)) check(book, options.copy(isRevisionB = isRevisionB), path)
    }

    @Test
    fun filesOfManyBoardsAreValid() = BOARDS.forEach { checkBoth(it) }

    @Test
    fun filesForEachPurposeAreValid() {
        for (path in listOf("padstacks_complex", "custom_pads", "tracks_arcs_vias")) {
            val book = kicadBook(path)
            val open = IpcPurpose.entries.flatMap { listOf(IpcOptions(it), IpcOptions(it, isRevisionB = true)) }
            val hidden = open.map { it.copy(hidesReferences = true, hidesNetNames = true) }
            for (options in open + hidden) check(book, options, path)
        }
    }

    @Test
    fun filesWithFewSectionsAreValid() {
        val least = setOf(IpcSection.COMPONENTS, IpcSection.OUTER_COPPER, IpcSection.PROFILE)
        val book = kicadBook("padstacks_complex")
        for (more in listOf(emptySet(), setOf(IpcSection.PACKAGES), setOf(IpcSection.PACKAGES, IpcSection.PAD_STACKS))) {
            check(book, IpcOptions(sections = least + more))
            if (more.isNotEmpty()) check(book, IpcOptions(sections = least + more, isRevisionB = true))
        }
        check(book, IpcOptions(sections = least + IpcSection.PARTS_LIST))
    }

    @Test
    fun netsInInchesAreValid() {
        checkBoth("issue12609", IpcOptions(sections = IpcSection.entries.toSet(), isMetric = false, decimals = 3))
    }

    @Test
    fun aFileWithSomethingElseInItIsNotValid() {
        val file = "<IPC-2581 revision=\"C\" xmlns=\"http://webstds.ipc.org/2581\"><Other/></IPC-2581>"
        assertFails { NEWER.newValidator().validate(StreamSource(ByteArrayInputStream(file.encodeToByteArray()))) }
    }

    private companion object {
        val NEWER = schema("IPC-2581C")
        val OLDER = schema("IPC-2581B1")

        fun schema(name: String): Schema = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .also { it.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, false) }
            .newSchema(StreamSource(ByteArrayInputStream(kicadFile("qa/data/pcbnew/ipc2581/$name.xsd"))))

        val BOARDS = listOf(
            "custom_pads", "notched_zones", "sliver", "tracks_arcs_vias", "issue7241", "issue10906", "issue22798", "padstacks_complex",
            "issue12609", "issue22794", "intersectingzones", "test_copper_graphics", "odbpp/pad_backdrill", "odbpp/slot_machining",
            "issue16658/issue16658", "variant_test/variant_test", "ipc2581/control-char-field", "ipc2581/user10-content",
            "ipc2581/dielectric-sublayer", "ipc2581/edgecuts-circles-only", "ipc2581/filled-silk-circle", "ipc2581/filled-tented-via",
            "ipc2581/textbox-border", "ipc2581/thirty-copper-layers", "ipc2581/whitespace-text",
        )
    }
}
