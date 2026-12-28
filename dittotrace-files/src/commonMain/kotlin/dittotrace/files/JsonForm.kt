package dittotrace.files

import dittotrace.syntax.ByteSink
import dittotrace.syntax.exact

/** A value of a JSON file is nothing that its form allows. */
class NotOfForm : Exception()

/** How values of one type are written as JSON, and read again. [read] stops with [NotOfForm] where the value is not right. */
class JsonForm<T>(val write: (T) -> Json, val read: (Json) -> T) {
    fun orNull(): JsonForm<T?> = JsonForm({ if (it == null) Json.Null else write(it) }, { if (it == Json.Null) null else read(it) })

    fun list(): JsonForm<List<T>> =
        JsonForm({ Json.Array(it.map(write)) }, { json -> (json as? Json.Array ?: throw NotOfForm()).items.map(read) })

    /** This for values that another type stands for. */
    fun <U> to(write: (U) -> T, read: (T) -> U): JsonForm<U> = JsonForm({ this.write(write(it)) }, { read(this.read(it)) })

    companion object {
        val FLAG: JsonForm<Boolean> = JsonForm(Json::Flag) { (it as? Json.Flag ?: throw NotOfForm()).value }
        val TEXT: JsonForm<String> = JsonForm(Json::Text) { (it as? Json.Text ?: throw NotOfForm()).value }

        /** Finite numbers that are not negative, so written that they are read as the same. */
        val AMOUNT: JsonForm<Double> =
            JsonForm({ value -> Json.Number(ByteSink().apply { exact(value) }.toByteArray().decodeToString()) }) {
                (it as? Json.Number)?.value?.takeIf { value -> value >= 0 && value.isFinite() } ?: throw NotOfForm()
            }

        fun whole(range: IntRange): JsonForm<Int> =
            JsonForm(Json::of) { json -> (json as? Json.Number)?.text?.toIntOrNull()?.takeIf { it in range } ?: throw NotOfForm() }

        /** One of an enumeration, by its name in small letters. */
        inline fun <reified T : Enum<T>> choice(): JsonForm<T> = choice(enumValues<T>().toList())

        /** Several of an enumeration, in the order in which they are declared, as sets are the same in any. */
        inline fun <reified T : Enum<T>> choices(): JsonForm<Set<T>> = choice<T>().list().to({ it.sorted() }, { it.toSet() })

        fun <T : Enum<T>> choice(entries: List<T>): JsonForm<T> {
            fun word(entry: T) = entry.name.lowercase().replace('_', ' ')
            val byWord = entries.associateBy(::word)
            return TEXT.to(::word) { byWord[it] ?: throw NotOfForm() }
        }
    }
}

/** An object of JSON with the members called [names], which has to have all of them and no others. */
class JsonMembers(json: Json, names: List<String>) {
    private val found = (json as? Json.Object)?.members?.takeIf { it.keys == names.toSet() } ?: throw NotOfForm()

    operator fun <T> get(name: String, form: JsonForm<T>): T = form.read(found.getValue(name))
}
