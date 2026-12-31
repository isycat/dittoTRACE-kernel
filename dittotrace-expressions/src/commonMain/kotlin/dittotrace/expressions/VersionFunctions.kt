package dittotrace.expressions

/** The functions that say what a repository knows of the design, or of one [file] of it. */
internal class VersionFunctions(private val repository: VersionControl?, private val file: String?, private val arguments: List<Value>) {
    /** The value of the function [name], or null where there is none that takes these arguments. */
    fun call(name: String): Value? = when {
        arguments.size > MOST_ARGUMENTS.getOrElse(name) { 0 } -> null
        name in OF_COMMIT -> shown(ofCommit(name))
        file != null -> null
        name in OF_REPOSITORY -> shown(ofRepository(name))
        name == "dirtysuffix" -> Value.Text(if (isDirty(flag(1))) text(0) ?: "-dirty" else "")
        else -> null
    }

    private fun shown(answer: String?) = Value.Text(if (answer.isNullOrEmpty()) "<unknown>" else answer)

    private fun ofCommit(name: String): String? {
        val commit = repository?.lastCommit(file ?: ".") ?: return null
        return when (name) {
            "identifier" -> commit.identifier.take(arguments.getOrNull(0)?.numberOrNull()?.toInt()?.coerceAtLeast(0) ?: Int.MAX_VALUE)
            "author" -> commit.author
            "authoremail" -> commit.authorEmail
            "committer" -> commit.committer
            "committeremail" -> commit.committerEmail
            else -> Dates.format((commit.time / Dates.SECONDS_IN_DAY).toInt(), text(0) ?: "ISO")
        }
    }

    private fun ofRepository(name: String): String? = when (name) {
        "branch" -> repository?.branch
        "nearestlabel" -> label()?.name
        "labeldistance" -> (label()?.distance ?: 0).toString()
        else -> if (isDirty(flag(0))) "1" else "0"
    }

    private fun text(index: Int): String? = arguments.getOrNull(index)?.toString()

    private fun flag(index: Int): Boolean = (arguments.getOrNull(index)?.numberOrNull() ?: 0.0) != 0.0

    private fun label() = repository?.nearestLabel(text(0).orEmpty(), flag(1))

    private fun isDirty(includingUntracked: Boolean) = repository?.isDirty(includingUntracked) == true

    private companion object {
        val OF_COMMIT = setOf("identifier", "author", "authoremail", "committer", "committeremail", "commitdate")
        val OF_REPOSITORY = setOf("branch", "nearestlabel", "labeldistance", "dirty")
        val MOST_ARGUMENTS =
            mapOf("identifier" to 1, "commitdate" to 1, "dirty" to 1, "nearestlabel" to 2, "labeldistance" to 2, "dirtysuffix" to 2)
    }
}
