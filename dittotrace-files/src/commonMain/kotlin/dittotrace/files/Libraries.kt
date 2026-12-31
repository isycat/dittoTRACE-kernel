package dittotrace.files

import dittotrace.model.pathFrom
import dittotrace.syntax.SyntaxError

/** A library that a design can use, called [name], in the file or folder at [path]. */
data class Library(val name: String, val path: String, val row: LibraryTable.Row, val isHidden: Boolean, val isOfProject: Boolean)

/** A [table] that could not be used, and [reason]. */
data class TableProblem(val table: String, val reason: String)

/** The libraries that tables name, in their order there. Where two have one name, the last stands, in the place of the first. */
class Libraries(val all: List<Library>, val problems: List<TableProblem> = emptyList()) {
    private val byName = all.associateBy { it.name }
    private val byPath = all.reversed().associateBy { it.path }

    operator fun get(name: String): Library? = byName[name]

    fun at(path: String): Library? = byPath[path]
}

/**
 * Finds the libraries of [kind] in the user's table at [global] and the project's at [project], and in the tables that they
 * name. [variables] are those a path can hold. [read] gives the content of a file, or null where there is none.
 */
fun findLibraries(
    kind: LibraryTable.Kind,
    global: String?,
    project: String?,
    variables: Map<String, String>,
    read: (path: String) -> ByteArray?,
): Libraries {
    val search = LibrarySearch(kind, LibraryPaths(variables), read)
    if (global != null) search.addRoot(global, isOfProject = false)
    if (project != null) search.addRoot(project, isOfProject = true)
    return Libraries(search.found.values.toList(), search.problems)
}

private class LibrarySearch(val kind: LibraryTable.Kind, val paths: LibraryPaths, val read: (path: String) -> ByteArray?) {
    val found = LinkedHashMap<String, Library>()
    val problems = mutableListOf<TableProblem>()

    fun addRoot(path: String, isOfProject: Boolean) {
        val file = read(path) ?: return
        add(path, file, isOfProject, isHidden = false, seen = mutableSetOf(path))
    }

    private fun add(path: String, file: ByteArray, isOfProject: Boolean, isHidden: Boolean, seen: MutableSet<String>) {
        if (file.isEmpty()) return
        val table = try {
            LibraryTable.parse(file)
        } catch (error: SyntaxError) {
            problems += TableProblem(path, error.message.orEmpty())
            return
        }
        if (table.kind != kind) {
            problems += TableProblem(path, "it names another kind of library")
            return
        }
        for (row in table.rows) {
            val at = pathFrom(path.substringBeforeLast('/', ""), paths.expanded(row.uri))
            val hides = isHidden || row.isHidden
            if (row.type != LibraryTable.NESTED) {
                found[row.name] = Library(row.name, at, row, hides, isOfProject)
            } else if (!row.isDisabled) {
                val nested = read(at)
                when {
                    nested == null -> problems += TableProblem(at, "there is no such file")
                    seen.add(at) -> add(at, nested, isOfProject, hides, seen)
                    else -> problems += TableProblem(at, "another table names it already")
                }
            }
        }
    }
}

/** Puts [variables] into paths. */
class LibraryPaths(private val variables: Map<String, String>) {
    /** The [path] with its variables put in. One that has no value stays as it is written. */
    fun expanded(path: String): String = expanded(path, emptySet())

    private fun expanded(path: String, used: Set<String>): String = if ('$' in path) {
        VARIABLE.replace(path) { match ->
            val name = match.groupValues.drop(1).first { it.isNotEmpty() }
            val value = if (name in used) null else value(name)
            value?.let { expanded(it, used + name) } ?: match.value
        }
    } else {
        path
    }

    /** The folders of KiCad's own libraries have the number of its version in their names, and any number will do. */
    private fun value(name: String): String? = variables[name] ?: STANDARD.matchEntire(name)?.let { match ->
        val folder = match.groupValues[1]
        variables.keys.filter { STANDARD.matchEntire(it)?.groupValues?.get(1) == folder }.maxOrNull()?.let(variables::get)
    }

    private companion object {
        val VARIABLE = Regex("""\$\{(\w+)\}|\$\((\w+)\)|\$(\w+)""")
        val STANDARD = Regex("""KICAD\d*_(SYMBOL_DIR|FOOTPRINT_DIR|3DMODEL_DIR|3RD_PARTY)""")
    }
}
