#!/usr/bin/env python3
"""Lists what changed in the files of KiCad's that the kernel was ported from, since the commit of upstream/PIN.

    tools/upstream-changes.py <KiCad checkout> [commit, branch or tag, origin/master where none is named]

Each row has a file of KiCad's, how many lines of code were added and taken out, and the Kotlin files made from it, the most
changed first. A header goes with the source file of its name. Blank lines and comments do not count. After them come the new
files in the folders that files were ported from. `git diff <PIN> <commit> -- <file>` in the checkout shows a change itself.

The checkout has to have both commits: `git fetch --depth 1 origin <commit>` gets one. Once the changes are in the kernel, put
the new commit into upstream/PIN and run tools/records.py.
"""
import collections
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
COMMENT = re.compile(r"\s*(//.*|/\*.*|\*.*)?")


def ported():
    """The Kotlin files made from each file of KiCad's."""
    result = collections.defaultdict(list)
    for line in (ROOT / "upstream/port-map.tsv").read_text().splitlines():
        if line and not line.startswith("#"):
            kotlin, source = line.split("\t")
            result[source].append(kotlin)
    del result["-"]
    return result


def made_from(path, sources):
    """The Kotlin files made from the file at [path], or from the source file that it is the header of."""
    if path in sources:
        return sources[path]
    header = pathlib.PurePath(path)
    is_header = header.suffix in (".h", ".hpp")
    return next((sources[other] for other in sources if is_header and pathlib.PurePath(other).stem == header.stem), [])


def changes(git, old, new):
    """Each changed file with its state, a letter of git's."""
    states = {}
    for line in git("diff", "--name-status", "--no-renames", old, new).splitlines():
        state, path = line.split("\t")
        states[path] = state
    return states


def code_lines(git, old, new, path):
    added = removed = 0
    for line in git("diff", "-U0", "-w", "--no-renames", old, new, "--", path).splitlines():
        if line.startswith(("+++", "---")) or line[:1] not in ("+", "-") or COMMENT.fullmatch(line[1:]):
            continue
        added += line[0] == "+"
        removed += line[0] == "-"
    return added, removed


def main():
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    checkout, new = sys.argv[1], (sys.argv[2:] or ["origin/master"])[0]
    old = (ROOT / "upstream/PIN").read_text().strip()

    def git(*arguments):
        found = subprocess.run(["git", "-C", checkout, *arguments], capture_output=True, check=False)
        if found.returncode:
            sys.exit(found.stderr.decode())
        return found.stdout.decode(errors="replace")

    sources = ported()
    folders = {str(pathlib.PurePath(source).parent) for source in sources}
    states = changes(git, old, new)
    rows = []
    for path, state in states.items():
        kotlin = made_from(path, sources) if state != "A" else []
        if kotlin:
            added, removed = code_lines(git, old, new, path)
            if added or removed:
                rows.append((path, added, removed, "gone" if state == "D" else "", ", ".join(kotlin)))
    print("KiCad file\tAdded\tRemoved\t\tKotlin files")
    for row in sorted(rows, key=lambda row: (-row[1] - row[2], row[0])):
        print(*row, sep="\t")
    for path, state in states.items():
        if state == "A" and str(pathlib.PurePath(path).parent) in folders:
            print(path, *code_lines(git, old, new, path), "new", "", sep="\t")


if __name__ == "__main__":
    main()
