#!/usr/bin/env python3
"""Writes the licence record (REUSE.toml) and the test ledger (parity/tests.tsv).

    tools/records.py <KiCad checkout at upstream/PIN> <glibc 2.39 sources> <zint 2.13.0 sources>

Both follow from upstream/port-map.tsv, from the headers of the files it names, and from the tests of both programs. A test
is ported where a Kotlin file mapped to its KiCad file has a test of the same name, letters and digits compared only, or
where parity/merged.tsv names the Kotlin test that also covers it.
"""
import fnmatch
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LICENCES = (
    ("Boost Software License|boost.org/LICENSE", "BSL-1.0"),
    ("Permission is hereby granted, free of charge", "MIT"),
    ("Permission to use, copy, modify, and/or distribute this software", "ISC"),
    ("Redistribution and use in source and binary forms", "BSD-3-Clause"),
    ("Licensed under the Apache License", "Apache-2.0"),
    ("SIL Open Font License", "OFL-1.1"),
    ("Lesser General Public", "LGPL-2.1-or-later"),
    ("GNU General Public License(?s:.{0,200}?)version 3", "GPL-3.0-or-later"),
    ("GNU General Public License(?s:.{0,200}?)version 2", "GPL-2.0-or-later"),
)


def rows(path):
    lines = (ROOT / path).read_text().splitlines()
    return [line.split("\t") for line in lines if line and not line.startswith("#")]


def tracked(pattern):
    found = subprocess.run(["git", "ls-files", "-co", "--exclude-standard", pattern], cwd=ROOT, capture_output=True, text=True, check=True)
    return sorted(found.stdout.split())


def port_map():
    result = {}
    for kotlin, source in rows("upstream/port-map.tsv"):
        result.setdefault(kotlin, []).extend([] if source == "-" else [source])
    return result


def notice(path):
    """The licences and the copyright lines in the comments of a file."""
    text = path.read_text(errors="replace")
    comments = text if path.name == "LICENSE" else "\n".join(re.findall(r"/\*.*?\*/|//[^\n]*", text, re.S))
    comments = re.sub(r"\n[ \t]*(\*|//)?[ \t]*", " \n", comments)
    comments = re.sub(r"Reserved Font \n(Name '[^']*')[^\n]*", r"Reserved Font \1", comments)
    flat = re.sub(r"\s+", " ", comments)
    licences = [name for pattern, name in LICENCES if re.search(pattern, flat, re.I)]
    if not licences:
        own = next((parent / "LICENSE" for parent in path.parents if parent.parent.name == "thirdparty"), None)
        if own and own.exists() and own != path:
            return notice(own)
        licences = ["GPL-3.0-or-later"]
    holders = []
    for line in re.findall(r"[Cc]opyright[^\n]*", comments):
        holder = re.sub(r"^[Cc]opyright\s*(\([cC]\)|©|:)?\s*", "", line).strip(" */.")
        if re.match(r"\d|The KiCad|KiCad", holder) and holder not in holders:
            holders.append(holder)
    return licences, holders


def write_reuse(kicad, others):
    out = [
        "# Written by tools/records.py from upstream/port-map.tsv and the headers of the files it names.",
        "version = 1",
        "",
        "[[annotations]]",
        'path = "**"',
        'SPDX-FileCopyrightText = "2026 The dittoTRACE authors"',
        'SPDX-License-Identifier = "AGPL-3.0-or-later"',
    ]
    groups = {}
    for kotlin, sources in port_map().items():
        if not sources:
            continue
        licences, holders = [], []
        for source in sources:
            origin, _, inside = source.rpartition(":")
            path = others[origin] / inside if origin else kicad / source
            for found, into in zip(notice(path), (licences, holders)):
                into.extend(item for item in found if item not in into)
        groups.setdefault((tuple(sorted(licences)), tuple(sorted(holders))), []).append(kotlin)
    for (licences, holders), files in sorted(groups.items(), key=lambda group: min(group[1])):
        out += ["", "[[annotations]]", "path = ["] + [f'    "{file}",' for file in sorted(files)] + ["]"]
        out += ["SPDX-FileCopyrightText = ["]
        out += [f"    {quoted(holder)}," for holder in (*holders, "2026 The dittoTRACE authors")]
        out += ["]", f'SPDX-License-Identifier = "{" AND ".join(licences)}"']
    (ROOT / "REUSE.toml").write_text("\n".join(out) + "\n")
    used = {name for licences, _ in groups for name in licences} | {"AGPL-3.0-or-later"}
    missing = [name for name in sorted(used) if not (ROOT / "LICENSES" / f"{name}.txt").exists()]
    if missing:
        sys.exit("no text in LICENSES for " + ", ".join(missing))


def quoted(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"') + '"'


def plain(name):
    return re.sub(r"[^a-z0-9]", "", name.lower())


def kicad_tests(kicad):
    macro = re.compile(r"^\s*BOOST_(AUTO_TEST_SUITE|FIXTURE_TEST_SUITE|AUTO_TEST_SUITE_END|AUTO_TEST_CASE|FIXTURE_TEST_CASE|"
                       r"DATA_TEST_CASE|DATA_TEST_CASE_F|AUTO_TEST_CASE_TEMPLATE)\s*\(([^)]*)", re.M)
    for path in sorted((kicad / "qa/tests").rglob("*.cpp")):
        suites = []
        for kind, inside in macro.findall(path.read_text(errors="replace")):
            names = [name.strip() for name in inside.split(",")]
            if kind.endswith("SUITE"):
                suites.append(names[0])
            elif kind.endswith("SUITE_END"):
                suites = suites[:-1]
            else:
                yield str(path.relative_to(kicad)), "/".join(suites), names[1 if kind.endswith("CASE_F") else 0]


def write_ledger(kicad):
    ported, written = {}, set()
    for kotlin, sources in port_map().items():
        if "Test/" not in kotlin:
            continue
        names = re.findall(r"@Test\s+fun `?(\w+)", (ROOT / kotlin).read_text())
        written.update(f"{pathlib.Path(kotlin).stem}.{name}" for name in names)
        for source in sources:
            ported.setdefault(source, {}).update({plain(name): f"{pathlib.Path(kotlin).stem}.{name}" for name in names})
    reasons = rows("parity/not-ported.tsv")
    merged = {case: kotlin for case, kotlin in rows("parity/merged.tsv")}
    out, count = ["# KiCad file\tTest\tState\tKotlin test, or why there is none"], {}
    used = set()
    for file, suite, case in kicad_tests(kicad):
        test = f"{suite}/{case}"
        kotlin = ported.get(file, {}).get(plain(case)) or merged.pop(test, None)
        reason = next((row for row in reasons if fnmatch.fnmatch(file, row[0]) or fnmatch.fnmatch(test, row[0])), None)
        if kotlin:
            state, note = "ported", kotlin
        elif reason:
            state, note = "not ported", reason[1]
            used.add(reason[0])
        else:
            state, note = "waiting", ""
        count[state] = count.get(state, 0) + 1
        out.append(f"{file}\t{test}\t{state}\t{note}".rstrip())
    (ROOT / "parity/tests.tsv").write_text("\n".join(out) + "\n")
    print("  ".join(f"{state} {number}" for state, number in sorted(count.items())))
    for test, kotlin in merged.items():
        print("not needed in merged.tsv:", test)
    for kotlin in sorted({kotlin for _, kotlin in rows("parity/merged.tsv")} - written):
        print("no such Kotlin test:", kotlin)
    for row in reasons:
        if row[0] not in used:
            print("no such test:", row[0])
    for file in ported:
        waiting = [line.split("\t")[1] for line in out if line.startswith(file + "\t") and "\twaiting" in line]
        if waiting:
            print("waiting in", file + ":", ", ".join(waiting))


def main():
    kicad, glibc, zint = map(pathlib.Path, sys.argv[1:4])
    known = port_map()
    for file in tracked("*Main/*.kt"):
        if file not in known and "testkit" not in file:
            print("not in the port map:", file)
    for file in known:
        if not (ROOT / file).exists():
            print("in the port map, but gone:", file)
    write_reuse(kicad, {"glibc": glibc, "zint": zint})
    write_ledger(kicad)


main()
