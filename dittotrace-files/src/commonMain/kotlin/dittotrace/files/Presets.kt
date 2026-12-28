package dittotrace.files

import dittotrace.syntax.SyntaxError

/** Settings under a name. */
data class Preset<T>(val name: String, val settings: T)

/** The presets that come with the program, and those of a person, which can be kept as a text. */
class Presets<T> internal constructor(
    private val kind: PresetKind<T>,
    val own: List<Preset<T>>,
    /** Presets by name that this version cannot read, as they are in the file. */
    private val unread: Map<String, Json>,
) {
    val all: List<Preset<T>> get() = kind.shipped + own

    /** Whether [name] is that of a preset that comes with the program, and so can be neither changed nor renamed nor removed. */
    fun isShipped(name: String): Boolean = kind.shipped.any { it.name == name }

    /** The names of presets that cannot be used, as a newer version has written them or the file is damaged. They stay in it. */
    val unreadable: List<String> get() = unread.keys.toList()

    /** What keeps a preset from having a name. */
    enum class NameProblem { EMPTY, TAKEN }

    operator fun get(name: String): Preset<T>? = all.find { it.name == name }

    /** What keeps [name] from being given to the preset that is now called [current], or to a new one. Capitals do not tell names apart. */
    fun nameProblem(name: String, current: String? = null): NameProblem? {
        val wanted = name.trim()
        val others = (all.map { it.name } + unread.keys) - setOfNotNull(current)
        return when {
            wanted.isEmpty() -> NameProblem.EMPTY
            others.any { it.equals(wanted, ignoreCase = true) } -> NameProblem.TAKEN
            else -> null
        }
    }

    /** A name for a copy of the preset called [name], as `PCBWay 2`. */
    fun nameForCopy(name: String): String {
        val stem = name.trim().replace(NUMBER, "").ifEmpty { "Preset" }
        return generateSequence(2) { it + 1 }.map { "$stem $it" }.first { nameProblem(it) == null }
    }

    /** These with [settings] as a further preset of one's own. */
    fun withNew(name: String, settings: T): Presets<T> {
        checkName(name)
        return Presets(kind, own + Preset(name.trim(), settings), unread)
    }

    /** These with other [settings] in the preset called [name], which has to be one's own. */
    fun withChanged(name: String, settings: T): Presets<T> = with(name) { it.copy(settings = settings) }

    fun withRenamed(name: String, to: String): Presets<T> {
        checkName(to, name)
        return with(name) { it.copy(name = to.trim()) }
    }

    /** These without the one called [name], which has to be one's own or one that is [unreadable]. */
    fun without(name: String): Presets<T> {
        if (name in unread) return Presets(kind, own, unread - name)
        return Presets(kind, own - ownOne(name), unread)
    }

    private fun with(name: String, change: (Preset<T>) -> Preset<T>): Presets<T> {
        val changed = ownOne(name)
        return Presets(kind, own.map { if (it == changed) change(it) else it }, unread)
    }

    private fun ownOne(name: String) = requireNotNull(own.find { it.name == name }) { "No preset of one's own is called $name" }

    private fun checkName(name: String, current: String? = null) {
        val problem = nameProblem(name, current)
        require(problem == null) { "A preset cannot be called '$name': $problem" }
    }

    /** The presets of one's own as a file. */
    fun write(): String {
        val written = own.associate { it.name to kind.write(it.settings) } + unread
        val presets = written.map { (name, settings) -> Json.Object(mapOf(NAME to Json.Text(name), SETTINGS to settings)) }
        return Json.Object(mapOf(kind.title to Json.Array(presets))).format(isSorted = false) + "\n"
    }

    internal fun withRead(preset: Json.Object): Presets<T> {
        val written = (preset.members[NAME] as? Json.Text)?.value?.trim().orEmpty()
        val name = if (nameProblem(written) == null) written else nameForCopy(written)
        val json = preset.members[SETTINGS] ?: Json.Null
        val settings = kind.read(json) ?: return Presets(kind, own, unread + (name to json))
        return withNew(name, settings)
    }

    private companion object {
        const val NAME = "name"
        const val SETTINGS = "settings"
        val NUMBER = Regex(" [0-9]+$")
    }
}

/** Settings of one kind that can be kept as presets. */
abstract class PresetKind<T> {
    /** What a file with such presets calls them. */
    abstract val title: String

    /** Those that come with the program. */
    abstract val shipped: List<Preset<T>>

    abstract fun write(settings: T): Json

    /** Reads what [write] has made. Null where something in it is not known, so that no setting is passed over without a word. */
    abstract fun read(json: Json): T?

    /** The shipped presets, before anybody has one of their own. */
    fun none(): Presets<T> = Presets(this, emptyList(), emptyMap())

    /**
     * Reads what [Presets.write] has made. One that has a name that is taken, as by a preset that a newer version ships, gets another. Null
     * where [text] is no such file.
     */
    fun read(text: String): Presets<T>? {
        val file = try {
            Json.parse(text) as? Json.Object
        } catch (_: SyntaxError) {
            null
        }
        val presets = file?.members[title] as? Json.Array ?: return null
        return presets.items.fold(none()) { read, item -> read.withRead(item as? Json.Object ?: return null) }
    }
}
