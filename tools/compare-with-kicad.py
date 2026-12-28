#!/usr/bin/env python3
"""Holds the kernel against KiCad itself, on KiCad's own designs.

    tools/compare-with-kicad.py results <kicad-cli> <KiCad checkout at upstream/PIN> [--record] [--show] [part of a path ...]
    tools/compare-with-kicad.py exports <kicad-cli> <KiCad checkout at upstream/PIN> [--record] [--show] [part of a path ...]
    tools/compare-with-kicad.py times <kicad-cli> <KiCad checkout> [operation or design ...] [--rounds=3]

`results` compares saved files, findings of the rule checks and zone fills on the designs of parity/compared.tsv, and says which
rows of it are no longer true. It fails where there are any, unless --record writes them down instead. --show also lists each
finding and each line that only one of the two has. What they differ in on purpose is in parity/differences.tsv.

`exports` does the same for the files that boards are made from: Gerber, drill, placement, IPC-2581 and IPC-D-356 files. It compares
what they say, and not in which order they do so or what they call their apertures.

Both take the designs that parity/compared.tsv has rows about, and with --record also others that are named by their whole path.

`times` runs dittotrace-bench on Linux native and KiCad in turns and prints the kernel's time as a share of KiCad's. It needs the
program that `gradlew :dittotrace-bench:linkReleaseExecutableLinuxX64` makes.

`tools/build-kicad.sh` makes the kicad-cli and the checkout. Without its patch, `times` finds nothing to time.
"""
import collections
import concurrent.futures
import contextlib
import json
import os
import pathlib
import re
import shutil
import statistics
import subprocess
import sys
import tempfile

import kicad_exports

ROOT = pathlib.Path(__file__).resolve().parent.parent
RECORD = ROOT / "parity/compared.tsv"
BENCH = ROOT / "dittotrace-bench/build/bin/linuxX64/releaseExecutable/dittotrace-bench.kexe"
ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
# The libraries that these are about are not part of KiCad's sources.
LEFT_OUT = ("lib_footprint", "lib_symbol", "footprint_link")
# KiCad stops looking for more findings of one kind about here, a few more or less by its threads. See drc_engine.cpp.
MOST = 199
SECONDS = 300
DESIGNS = {
    "pic_programmer": "demos/pic_programmer/pic_programmer",
    "video": "demos/video/video",
    "cm5_minima": "demos/cm5_minima/CM5_MINIMA_3",
    "jetson": "demos/jetson-agx-thor-baseboard/jetson-agx-thor-baseboard",
    "vme-wren": "demos/vme-wren/vme-wren",
}


def environment(cli, folder):
    result = dict(os.environ, KICAD_CONFIG_HOME=str(folder / "config"))
    # KiCad's results depend on the processor where glibc uses fused multiply-add; the kernel's are those without it.
    result["GLIBC_TUNABLES"] = "glibc.cpu.hwcaps=-FMA,-AVX2,-FMA4"
    if any((parent / "CMakeCache.txt").exists() for parent in cli.parents):
        result["KICAD_RUN_FROM_BUILD_DIR"] = "1"
    return result


def ask_kicad(design, target, cli, variables):
    """Leaves in the folder [target] what KiCad makes of [design], which it may write over."""
    kind = "pcb" if design.suffix == ".kicad_pcb" else "sch"
    original = design.read_bytes()

    def run(*arguments):
        subprocess.run([cli, kind, *arguments, design], env=variables, timeout=SECONDS, capture_output=True, check=False)

    target.mkdir()
    check = ["drc", "--all-track-errors"] if kind == "pcb" else ["erc"]
    run(*check, "--format", "json", "--severity-all", "--severity-exclusions", "-o", target / "findings")
    if kind == "pcb":
        run("drc", "--refill-zones", "--save-board", "--format", "json", "-o", target / "ignored")
        shutil.copy(design, target / "filled")
        design.write_bytes(original)
    run("upgrade", "--force")
    shutil.copy(design, target / "saved")
    design.write_bytes(original)


def difference(ours, theirs, of):
    more, fewer = sum((ours - theirs).values()), sum((theirs - ours).values())
    return "same" if more == fewer == 0 else f"{fewer} {of} only KiCad's, {more} only the kernel's"


def saved(folder, original):
    known = set(ID.findall(original.lower()))
    text = (folder / "saved").read_text(errors="replace")
    return collections.Counter(ID.sub(lambda found: found[0] if found[0] in known else "new", text).splitlines())


def findings(folder, original):
    known = set(ID.findall(original.lower()))
    text = (folder / "findings").read_text()
    if text.startswith("{"):
        report = json.loads(text)
        sheets = report.get("sheets", [report])
        found = [entry for sheet in sheets for entry in sheet.get("violations", []) + sheet.get("unconnected_items", [])]
        # KiCad also lists the exclusions of a project that nothing fits any more. Those name no item.
        found = [entry for entry in found if entry["items"] or not entry.get("excluded")]
        rows = [(entry["type"], [item["uuid"].lower() for item in entry["items"]]) for entry in found]
    else:
        rows = [(line.split("\t")[0], [name for name in line.split("\t")[1].split(",") if name]) for line in text.splitlines()]
    # Items that the file gives no id have new ones each time. A broken outline has many places that it can be reported at.
    return collections.Counter(
        (kind, "" if kind == "invalid_outline" else ",".join(sorted(name if name in known else "new" for name in ids)))
        for kind, ids in rows
        if not kind.startswith(LEFT_OUT)
    )


def both_findings(ours, theirs, original):
    """The findings of both, without the kinds of which KiCad stops the search, as long as the kernel has found as many."""
    ours, theirs = findings(ours, original), findings(theirs, original)
    counts = [collections.Counter(), collections.Counter()]
    for found, count in zip((ours, theirs), counts):
        for (kind, _), number in found.items():
            count[kind] += number
    cut = {kind for kind, count in counts[1].items() if counts[0][kind] >= count >= MOST}
    return [collections.Counter({row: count for row, count in found.items() if row[0] not in cut}) for found in (ours, theirs)]


def pieces(folder):
    """The pieces of the fills of all zones but teardrops, each by its layer and corners."""
    result = collections.Counter()
    for zone in re.findall(r"\n\t\(zone\n.*?\n\t\)", (folder / "filled").read_text(), re.S):
        for piece in [] if "(teardrop" in zone else re.findall(r"\(filled_polygon.*?\n\t\t\)", zone, re.S):
            corners = re.findall(r"\(xy (\S+) (\S+)\)", piece)
            result[re.search(r'\(layer "([^"]+)', piece)[1], tuple(corners)] += 1
    return result


def same_corners(piece):
    layer, corners = piece
    return layer, tuple(sorted(corners))


def area(found):
    total = 0.0
    for (_, corners), count in found.items():
        points = [(float(x), float(y)) for x, y in corners]
        total += count * abs(sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(points, points[1:] + points[:1]))) / 2
    return total


def fill_difference(ours, theirs):
    def sorted_corners(found):
        result = collections.Counter()
        for piece, count in found.items():
            result[same_corners(piece)] += count
        return result

    result = difference(sorted_corners(ours), sorted_corners(theirs), "pieces")
    if result == "same" or not theirs:
        return result
    return f"{result}, area {100 * (area(ours) / area(theirs) - 1):+.3f} %"


def compared(ours, theirs, path, original):
    if (ours / "failure").exists():
        return {"saved": "the kernel failed"}
    kinds = {
        "saved": lambda: difference(saved(ours, original), saved(theirs, original), "lines"),
        "findings": lambda: difference(*both_findings(ours, theirs, original), "findings"),
    }
    if path.endswith("_pcb"):
        kinds["filled"] = lambda: fill_difference(pieces(ours), pieces(theirs))
    return {kind: compare() if (theirs / kind).exists() else "KiCad gives none" for kind, compare in kinds.items()}


def recorded():
    lines = [line.split("\t") for line in RECORD.read_text().splitlines() if line and not line.startswith("#")]
    return {(path, kind): result for path, kind, result in lines}


def show(path, ours, theirs, what):
    for who, found in (("KiCad", theirs - ours), ("kernel", ours - theirs)):
        for row, count in sorted(found.items(), key=str):
            print(path, f"{what} only {who}", count, *([row] if isinstance(row, str) else row), sep="\t")


@contextlib.contextmanager
def made(task, cli, checkout, paths, kinds=()):
    """Copies the designs, lets the kernel do [task] with them, and gives the copies, its results, a folder for KiCad's, and a pool.

    With [kinds], the task makes only those files."""
    with tempfile.TemporaryDirectory(prefix="compare-") as name:
        folder = pathlib.Path(name)
        for part in ("demos", "qa/data"):
            shutil.copytree(checkout / part, folder / "designs" / part, symlinks=True)
        (folder / "list").write_text("\n".join(paths))
        arguments = ["-Presults=" + ",".join((str(folder / "ours"), str(folder / "list"), *kinds)), f"-Pkicad.checkout={checkout}"]
        subprocess.run([ROOT / "gradlew", "-q", f":dittotrace-bench:{task}", *arguments], cwd=ROOT, check=True)
        (folder / "theirs").mkdir()
        with concurrent.futures.ThreadPoolExecutor(os.cpu_count()) as pool:
            yield folder / "designs", folder / "ours", folder / "theirs", lambda *job: pool.submit(*job, cli, environment(cli, folder))


def report(paths, before, after, options):
    """Says or writes down what of [after] is not as [before] has it."""
    changed = [key for key in after if after[key] != before.get(key)]
    for key in changed:
        print(*key, f"was: {before.get(key)}", f"is: {after[key]}", sep="\t")
    of_wanted = [result for (path, _), result in after.items() if path in paths]
    print(f"{len(paths)} designs, {len(of_wanted)} comparisons, {of_wanted.count('same')} the same as KiCad's, {len(changed)} changed")
    if "--record" in options:
        head = [line for line in RECORD.read_text().splitlines() if line.startswith("#")]
        rows = sorted((recorded() | after).items())
        RECORD.write_text("\n".join(head + ["\t".join((*key, result)) for key, result in rows if key[1]]) + "\n")
    return 1 if changed and "--record" not in options else 0


def rows_of(kinds, checkout, wanted):
    """The recorded rows of some [kinds] about the designs that are [wanted], and those designs with new ones named in full."""
    before = {key: result for key, result in recorded().items() if key[1] in kinds}
    paths = [path for path in dict.fromkeys(path for path, _ in before) if not wanted or any(part in path for part in wanted)]
    return paths + [path for path in wanted if path not in paths and (checkout / path).is_file()], before


def results(cli, checkout, wanted, options):
    paths, before = rows_of(("saved", "findings", "filled"), checkout, wanted)
    after = dict(before)
    with made("jvmResults", cli, checkout, paths) as (designs, ours, theirs, start):
        for job in [start(ask_kicad, designs / path, theirs / str(i)) for i, path in enumerate(paths)]:
            job.result()
        for i, path in enumerate(paths):
            original = (checkout / path).read_text(errors="replace")
            for kind, result in compared(ours / str(i), theirs / str(i), path, original).items():
                after[path, kind] = result
            if "--show" in options and (theirs / str(i) / "saved").exists() and (ours / str(i) / "saved").exists():
                show(path, saved(ours / str(i), original), saved(theirs / str(i), original), "line")
            if "--show" in options and (theirs / str(i) / "findings").exists():
                show(path, *both_findings(ours / str(i), theirs / str(i), original), "finding")
    return report(paths, before, after, options)


def exports(cli, checkout, wanted, options):
    kinds = {kind: f"export {kind}" for kind in kicad_exports.KINDS}
    paths, before = rows_of(kinds.values(), checkout, wanted)
    after = dict(before)
    with made("jvmExports", cli, checkout, paths, kinds) as (designs, ours, theirs, start):
        asked = [(i, path, kind) for i, path in enumerate(paths) for kind in kinds if kicad_exports.is_made(designs / path, kind)]
        for job in [start(kicad_exports.ask, designs / path, theirs / str(i) / kind, kind) for i, path, kind in asked]:
            job.result()
        folders = [(ours / str(i), theirs / str(i), kind) for i, _, kind in asked]
        with concurrent.futures.ProcessPoolExecutor(os.cpu_count()) as pool:
            for (_, path, kind), result in zip(asked, pool.map(kicad_exports.result, *zip(*folders))):
                after[path, kinds[kind]] = result
        for i, path, kind in asked if "--show" in options else []:
            for name, own, other in kicad_exports.differences(ours / str(i) / kind, theirs / str(i) / kind):
                show(path, own, other, f"{kinds[kind]}\t{name}")
    return report(paths, before, after, options)


def times(cli, checkout, wanted, rounds):
    designs = [name for name in DESIGNS if name in wanted] or list(DESIGNS)
    operations = [name for name in wanted if name not in DESIGNS]
    found = collections.defaultdict(list)

    def note(who, output):
        for line in output.splitlines():
            cells = line.split("\t")
            if len(cells) == 5 and cells[0] != "operation":
                found[cells[1], cells[0], who].append(float(cells[3]))

    def run(*command, **variables):
        return subprocess.run(command, env=environment(cli, folder) | variables, capture_output=True, text=True, check=False).stdout

    with tempfile.TemporaryDirectory(prefix="compare-") as name:
        folder = pathlib.Path(name)
        for design in designs:
            path = pathlib.Path(DESIGNS[design])
            shutil.copytree(checkout / path.parent, folder / path.parent)
        # In turns, since other work on the machine slows down whatever runs at that moment.
        for _ in range(rounds):
            for design in designs:
                note("kernel", run(BENCH, design, *operations))
                for kind in ("pcb", "sch"):
                    # KiCad may use all of the processor here, so that its speed is what its users have.
                    only = {"KT_ONLY": operations[0]} if len(operations) == 1 else {}
                    file = folder / f"{DESIGNS[design]}.kicad_{kind}"
                    note("kicad", run(cli, kind, "upgrade", "--force", file, KT_TIMES=design, GLIBC_TUNABLES="", **only))
    print("operation\tdesign\tkernel ms\tKiCad ms\tshare")
    for design, operation, who in list(found):
        ours, theirs = found[design, operation, "kernel"], found.get((design, operation, "kicad"))
        if who == "kernel" and theirs and (not operations or operation in operations):
            a, b = statistics.median(ours), statistics.median(theirs)
            print(f"{operation}\t{design}\t{a:.1f} ({min(ours):.1f}-{max(ours):.1f})\t{b:.1f} ({min(theirs):.1f}-{max(theirs):.1f})\t{100 * a / b:.0f} %")


def main():
    options = [word for word in sys.argv[1:] if word.startswith("--")]
    words = [word for word in sys.argv[1:] if not word.startswith("--")]
    if len(words) < 3 or words[0] not in ("results", "exports", "times"):
        sys.exit(__doc__)
    cli, checkout = (pathlib.Path(word).resolve() for word in words[1:3])
    if words[0] in ("results", "exports"):
        sys.exit((results if words[0] == "results" else exports)(cli, checkout, words[3:], options))
    times(cli, checkout, words[3:], next((int(word.split("=")[1]) for word in options if word.startswith("--rounds=")), 3))


if __name__ == "__main__":
    main()
