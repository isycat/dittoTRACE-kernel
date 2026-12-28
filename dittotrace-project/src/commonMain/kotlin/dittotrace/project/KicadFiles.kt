package dittotrace.project

import dittotrace.files.Json
import dittotrace.model.normalizedPath
import dittotrace.model.pathFrom
import dittotrace.syntax.SyntaxError

/**
 * The files of a KiCad project: those that make the [schematic] and the [board], and in [files] also all others that they name. The
 * [unused] ones are those that it does not take in.
 */
internal class KicadFiles(
    val name: String,
    val schematic: String?,
    val board: String?,
    val files: Map<String, ByteArray>,
    val unused: UnusedFiles,
) {
    val settingsFile: String get() = "$name.kicad_pro"
    val rulesFile: String get() = "$name.kicad_dru"
}

/** Files in the directory of a project that nothing names, files outside of it that something names, and those that are not there. */
internal class UnusedFiles(val others: List<String>, val outside: List<String>, val missing: List<String>)

/**
 * Finds the files of the project of KiCad that [file] is one of, at the top of [directory]: the schematic and the board of the same
 * name. Stops with a [ProjectError] where there is no such project.
 */
internal fun kicadFiles(directory: ProjectDirectory, file: String): KicadFiles {
    val name = nameOf(checkedPath(file))
    val names = directory.list("").toSet()
    val settings = "$name.kicad_pro"
    val named = directory.read(settings)?.let(::settingsIn)?.list("schematic.top_level_sheets").orEmpty()
        .mapNotNull { (it as? Json.Object)?.text("filename") }
    val schematic = (listOf("$name.kicad_sch") + named).find { it in names || (isSafePath(it) && directory.read(it) != null) }
    val board = "$name.kicad_pcb".takeIf { it in names }
    if (schematic == null && board == null && settings !in names) refuse("There is no project $name")
    return KicadCollector(directory, name, schematic, board).run()
}

internal fun settingsIn(file: ByteArray): Json.Object? = try {
    Json.parse(file.decodeToString()) as? Json.Object
} catch (_: SyntaxError) {
    null
}

/** Finds all in the [directory] that a file of the project names: sheets, libraries, models of parts, drawing sheets and data sheets. */
private class KicadCollector(
    private val directory: ProjectDirectory,
    private val name: String,
    private val schematic: String?,
    private val board: String?,
) {
    private val lists = HashMap<String, Map<String, String>>()
    private val files = LinkedHashMap<String, ByteArray>()
    private val waiting = ArrayDeque<String>()
    private val missing = LinkedHashSet<String>()
    private val outside = LinkedHashSet<String>()

    fun run(): KicadFiles {
        schematic?.let(::addNamed)
        board?.let(::addNamed)
        for (file in listOf("$name.kicad_pro", "$name.kicad_dru")) find(file)?.let(::add)
        for (name in list("").values) if (name in TABLES || name.endsWith(".kicad_jobset")) add(name)
        while (waiting.isNotEmpty()) scan(waiting.removeFirst())
        return KicadFiles(name, schematic, board, files, UnusedFiles(others(), outside.sorted(), missing.sorted()))
    }

    /** What is in a directory: the names as they are, by their lower case, as designs from Windows can name files in either. */
    private fun list(path: String): Map<String, String> = lists.getOrPut(path) { directory.list(path).associateBy { it.lowercase() } }

    /** The path of the file or, where it ends in `/`, the directory at [path] as the directory spells it. Null where there is none. */
    private fun find(path: String): String? {
        val steps = path.removeSuffix("/").split('/')
        var found = ""
        for ((i, step) in steps.withIndex()) {
            val name = if (i < steps.lastIndex || path.endsWith('/')) "$step/" else step
            val names = list(found.removeSuffix("/"))
            found += names[name.lowercase()] ?: return null
        }
        return found
    }

    private fun addNamed(path: String) {
        val found = find(path)
        if (found == null) missing += path else add(found)
    }

    private fun add(path: String) {
        if (path in files || path in missing) return
        val bytes = if (isSafePath(path)) directory.read(path) else null
        if (bytes == null) {
            missing += path
            return
        }
        files[path] = bytes
        val isOfKicad = ".kicad_" in path.substringAfterLast('/') && extensionOf(path) != "kicad_jobset"
        if (isOfKicad || path in TABLES || extensionOf(path) in CIRCUITS) waiting += path
        val folder = path.substringBeforeLast('/', "")
        if (extensionOf(path) in MODELS) {
            // KiCad shows one form of a model and exports another one of the same name.
            for (name in list(folder).values) {
                if (extensionOf(name) in MODELS && nameOf(name) == nameOf(path)) add(if (folder.isEmpty()) name else "$folder/$name")
            }
        }
    }

    private fun addAll(folder: String) {
        for (name in list(folder.removeSuffix("/")).values) {
            if (isLocal(name)) continue
            if (name.endsWith('/')) addAll(folder + name) else add(folder + name)
        }
    }

    private fun scan(path: String) {
        val bytes = files.getValue(path)
        if (path.endsWith(".kicad_pro")) {
            scan(settingsIn(bytes) ?: return)
            return
        }
        val folder = path.substringBeforeLast('/', "")
        forEachText(bytes) { addText(folder, it) }
        if (extensionOf(path) in CIRCUITS) for (match in INCLUDED.findAll(bytes.decodeToString())) addText(folder, match.groupValues[1])
    }

    private fun addText(folder: String, text: String) {
        val inProject = inProject(text)
        if (inProject != null) return addFromProject(inProject, isNeeded = true)
        // Sheets are named from where the sheet is that shows them, and most else from the project.
        if (!addPlain(folder, text) && folder.isNotEmpty()) addPlain("", text)
    }

    /** The settings also say where exports went, which is not part of the project. */
    private fun scan(settings: Json.Object) {
        for (name in FILE_SETTINGS) settings.text(name)?.let { text -> inProject(text)?.let { addFromProject(it) } ?: addPlain("", text) }
        for (text in settings.members("text_variables").values) if (text is Json.Text) inProject(text.value)?.let { addFromProject(it) }
    }

    /** Adds what is at [text] in the project. Settings can also name what is not there yet, which is then not [isNeeded]. */
    private fun addFromProject(text: String, isNeeded: Boolean = false) {
        val path = normalizedPath(text.replace('\\', '/'))
        when {
            path.isEmpty() -> Unit
            path.startsWith("../") || path == ".." -> outside += path
            else -> {
                val file = find(path)
                val folder = if (file == null) find("${path.removeSuffix("/")}/") else null
                when {
                    file != null -> add(file)
                    folder != null -> addAll(folder)
                    isNeeded -> missing += path
                }
            }
        }
    }

    /** Adds the file that is called [text] in [folder], if there is one. Most texts are something else. */
    private fun addPlain(folder: String, text: String): Boolean {
        val path = pathFrom(folder, text)
        if (path.startsWith('/') || path.startsWith("../") || DRIVE.matches(path)) {
            if (".kicad_" in path || extensionOf(path) in MODELS) outside += path
            return false
        }
        val isNamed = extensionOf(path) !in NOT_NAMED && !isLocal(path.substringAfterLast('/'))
        val found = if (isNamed && !path.endsWith('/')) find(path) else null
        found?.let(::add)
        return found != null
    }

    private fun others(): List<String> {
        val folders = files.keys.flatMapTo(hashSetOf("")) { path ->
            path.indices.filter { path[it] == '/' }.map { path.substring(0, it + 1) }
        }
        return folders.sorted().flatMap { folder ->
            list(folder.removeSuffix("/")).values.map { folder + it }.filter { path ->
                path !in files && path !in folders && !isLocal(path.removeSuffix("/").substringAfterLast('/'))
            }
        }.sorted()
    }

    private companion object {
        val TABLES = setOf("sym-lib-table", "fp-lib-table", "design-block-lib-table")
        val MODELS = setOf("wrl", "wrz", "step", "stp", "stpz")

        /** Models of parts for SPICE, which can include others. */
        val CIRCUITS = setOf("lib", "sub", "cir", "mod", "spice")
        val INCLUDED = Regex("""^[ \t]*\.(?:include|inc|lib)[ \t]+([^\s"']+)""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

        /** The settings that name files: drawing sheets, and what is set up for simulation. */
        val FILE_SETTINGS =
            listOf("schematic.page_layout_descr_file", "pcbnew.page_layout_descr_file", "schematic.ngspice.workbook_filename")

        /** What another project in the same directory can be named by. */
        val NOT_NAMED = setOf("kicad_pcb", "kicad_pro", ProjectHead.EXTENSION)
        val DRIVE = Regex("[A-Za-z]:/.*")
    }
}

private fun extensionOf(path: String) = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()

private val PROJECT_VARIABLES = listOf("\${KIPRJMOD}", "\$(KIPRJMOD)")

/** The path in the project that [text] starts from its directory with; null where it does not. */
private fun inProject(text: String): String? =
    PROJECT_VARIABLES.find(text::startsWith)?.let { text.substring(it.length).trimStart('/', '\\') }

/** Gives [use] each text in quotes that can name a file: those with a point, or with a variable that stands for a directory. */
private inline fun forEachText(file: ByteArray, use: (String) -> Unit) {
    var at = 0
    while (at < file.size) {
        if (file[at++] != QUOTE) continue
        val start = at
        var hasPoint = false
        var isPlain = true
        while (at < file.size && file[at] != QUOTE) {
            when (file[at]) {
                POINT, DOLLAR -> hasPoint = true
                ESCAPE -> {
                    isPlain = false
                    at++
                }
                LINE_END -> isPlain = false
            }
            at++
        }
        val end = minOf(at++, file.size)
        if (!hasPoint || end - start !in 1..LONGEST) continue
        val text = file.decodeToString(start, end)
        if ('\n' !in text) use(if (isPlain) text else text.replace(ESCAPED) { it.groupValues[1] })
    }
}

private const val QUOTE = '"'.code.toByte()
private const val POINT = '.'.code.toByte()
private const val DOLLAR = '$'.code.toByte()
private const val ESCAPE = '\\'.code.toByte()
private const val LINE_END = '\n'.code.toByte()
private const val LONGEST = 1000
private val ESCAPED = Regex("""\\(.)""")
