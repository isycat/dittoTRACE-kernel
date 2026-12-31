package dittotrace.expressions

import kotlin.test.Test

/** Ported from KiCad's test_text_eval_parser_vcs.cpp. */
class VersionControlExpressionTest {
    @Test
    fun vcsIdentifierFormatting() = ofRepository(
        $$"""
            @{vcsidentifier()} => 0123456789abcdef0123456789abcdef01234567
            @{vcsidentifier(40)} => 0123456789abcdef0123456789abcdef01234567
            @{vcsidentifier(7)} => 0123456
            @{vcsidentifier(12)} => 0123456789ab
            @{vcsidentifier(4)} => 0123
            @{vcsfileidentifier(".")} => 0123456789abcdef0123456789abcdef01234567
            @{vcsfileidentifier(".", 8)} => 01234567
            @{vcsfileidentifier("unknown.txt")} => <unknown>
            """,
    )

    @Test
    fun vcsBranchAndAuthorInfo() = ofRepository(
        $$"""
            @{vcsbranch()} => main
            @{vcsauthor()} => Test Author
            @{vcsauthoremail()} => author@kicad.example
            @{vcscommitter()} => Test Committer
            @{vcscommitteremail()} => committer@kicad.example
            @{vcsfileauthoremail(".")} => author@kicad.example
            @{vcsfilecommitteremail(".")} => committer@kicad.example
            """,
    )

    @Test
    fun vcsDirtyStatus() = ofRepository(
        $$"""
            @{vcsdirty()} => 0
            @{vcsdirty(0)} => 0
            @{vcsdirty(1)} => 1
            """,
    )

    @Test
    fun vcsDirtySuffix() = ofRepository(
        $$"""
            [@{vcsdirtysuffix()}] => []
            [@{vcsdirtysuffix("-modified")}] => []
            [@{vcsdirtysuffix("+", 1)}] => [+]
            """,
    )

    @Test
    fun vcsLabelsAndDistance() = ofRepository(
        $$"""
            @{vcsnearestlabel()} => v1.0
            @{vcsnearestlabel("v*")} => v1.0
            @{vcsnearestlabel("", 1)} => nightly
            @{vcslabeldistance()} => 12
            @{vcslabeldistance("v*")} => 12
            @{vcslabeldistance("", 1)} => 3
            """,
    )

    @Test
    fun vcsCommitDate() = ofRepository(
        $$"""
            @{vcscommitdate()} => 2024-10-04
            @{vcscommitdate("ISO")} => 2024-10-04
            @{vcscommitdate("US")} => 10/04/2024
            @{vcscommitdate("EU")} => 04/10/2024
            @{vcsfilecommitdate(".")} => 2024-10-04
            """,
    )

    @Test
    fun vcsMixedExpressions() = ofRepository(
        $$"""
            Version: @{vcsbranch()} => Version: main
            Author: @{vcsauthor()} <@{vcsauthoremail()}> => Author: Test Author <author@kicad.example>
            Built from @{vcsnearestlabel()}@{vcsdirtysuffix()} => Built from v1.0
            Distance: @{vcslabeldistance() + 0} => Distance: 120
            """,
    )

    @Test
    fun vcsContextPathOverride() = check(
        $$"""
            @{vcsidentifier(7)} => <unknown>
            @{vcsbranch()} => <unknown>
            @{vcsdirty()} => 0
            """,
    )

    private fun ofRepository(table: String) = check(table, surroundings = FixedSurroundings(Repository))

    private object Repository : VersionControl {
        override val branch = "main"

        override fun lastCommit(path: String): VersionControl.Commit? {
            if (path != ".") return null
            return VersionControl.Commit(
                identifier = "0123456789abcdef0123456789abcdef01234567",
                time = 1_728_000_000,
                author = "Test Author",
                authorEmail = "author@kicad.example",
                committer = "Test Committer",
                committerEmail = "committer@kicad.example",
            )
        }

        override fun nearestLabel(pattern: String, anyLabel: Boolean) =
            if (anyLabel) VersionControl.Label("nightly", 3) else VersionControl.Label("v1.0", 12)

        override fun isDirty(includingUntracked: Boolean) = includingUntracked
    }
}
