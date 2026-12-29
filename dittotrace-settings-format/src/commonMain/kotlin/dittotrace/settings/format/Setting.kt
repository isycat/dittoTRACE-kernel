package dittotrace.settings.format

import dittotrace.drawing.Color
import dittotrace.drawing.format.COLOR
import dittotrace.files.Json
import dittotrace.model.Layer
import dittotrace.syntax.formatNumber
import dittotrace.yaml.ValueKind
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.read
import dittotrace.yaml.write
import kotlin.math.abs
import kotlin.math.roundToInt

/** One setting that KiCad's project files have at [path] and that is called [word] here. Where it is [usual] it is not written. */
class Setting<T : Any> internal constructor(
    internal val path: String,
    internal val word: String,
    /** How the value is written; null for one that is any text. */
    internal val kind: ValueKind<T>?,
    internal val usual: T?,
    private val ofJson: (Json) -> T?,
    private val toJson: (T) -> Json,
) {
    /** What [json] says; null where that is not what such a setting can be. */
    internal fun value(json: Json): T? = ofJson(json)?.takeIf { ofJson(toJson(it)) == it }

    internal val usualJson: Json? get() = usual?.let(toJson)

    internal fun write(yaml: YamlWriter, value: T) {
        if (kind == null) yaml.text(word, value.toString()) else yaml.line(word) { write(kind, value) }
    }

    internal fun read(node: YamlNode): Json {
        @Suppress("UNCHECKED_CAST") // A setting without a kind is a text.
        if (kind == null) return toJson(node.text() as T)
        val line = node.line()
        return toJson(line.read(kind)).also { line.finish() }
    }

    internal fun json(value: Any): Json {
        @Suppress("UNCHECKED_CAST") // Only values that this setting read are given to it.
        return toJson(value as T)
    }
}

private val TRUE_FALSE: ValueKind<Boolean> = ValueKind.choice(mapOf("true" to true, "false" to false))

internal const val MILLIMETRE = 1e6

/** The thousandth of an inch, in nanometres. */
internal const val MIL = 25_400.0
private const val ROUNDING = 1e-2

/** A list of settings in the order in which they are written. */
open class SettingTable {
    internal val all = ArrayList<Setting<*>>()

    private fun <T : Any> added(setting: Setting<T>): Setting<T> = setting.also { all += it }

    /** A length, which the project file has in units of so many nanometres as [unit] says. */
    fun length(path: String, word: String, usual: Int? = null, unit: Double = MILLIMETRE): Setting<Int> = added(
        Setting(path, word, ValueKind.LENGTH, usual, { (it as? Json.Number)?.let { json -> nanometres(json.value * unit) } }) {
            if (unit == 1.0) Json.of(it) else decimal(it / unit)
        },
    )

    fun number(path: String, word: String, usual: Double? = null): Setting<Double> =
        added(Setting(path, word, ValueKind.NUMBER, usual, { (it as? Json.Number)?.value }, ::decimal))

    fun whole(path: String, word: String, usual: Int? = null): Setting<Int> =
        added(Setting(path, word, ValueKind.COUNT, usual, ::whole, Json::of))

    fun flag(path: String, word: String, usual: Boolean? = null): Setting<Boolean> =
        added(Setting(path, word, TRUE_FALSE, usual, { (it as? Json.Flag)?.value }, Json::Flag))

    /** One of [words], for which the project file has the number at the same place in the list, counted from [first]. */
    fun choice(path: String, word: String, words: List<String>, usual: Int?, first: Int = 0): Setting<Int> {
        val numbers = words.withIndex().associate { it.value to it.index + first }
        return added(Setting(path, word, ValueKind.choice(numbers), usual, { whole(it)?.takeIf(numbers::containsValue) }, Json::of))
    }

    fun layer(path: String, word: String, usual: Layer? = null): Setting<Layer> = added(
        Setting(path, word, ValueKind.LAYER, usual, { (it as? Json.Text)?.value?.let(Layer::ofFileName) }) { Json.Text(it.fileName) },
    )

    fun color(path: String, word: String): Setting<Color> = added(
        Setting(path, word, COLOR, Color.UNSPECIFIED, { (it as? Json.Text)?.value?.let(Color::parse) }) { Json.Text(it.toCss()) },
    )

    fun text(path: String, word: String, usual: String = ""): Setting<String> =
        added(Setting(path, word, null, usual, { (it as? Json.Text)?.value }, Json::Text))

    internal fun find(word: String): Setting<*>? = all.find { it.word == word }
}

private fun nanometres(value: Double): Int? =
    if (abs(value) < Int.MAX_VALUE && abs(value - value.roundToInt()) < ROUNDING) value.roundToInt() else null

private fun whole(json: Json): Int? = (json as? Json.Number)?.value?.takeIf { it == it.toInt().toDouble() }?.toInt()

internal fun decimal(value: Double): Json.Number = Json.Number(formatNumber(value).let { if ('.' in it || 'e' in it) it else "$it.0" })
