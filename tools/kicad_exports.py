"""Asks KiCad for the files that boards are made from, and holds the kernel's against them. For compare-with-kicad.py."""
import collections
import re
import shutil
import subprocess
import xml.etree.ElementTree as ElementTree

import gerber_objects

SECONDS = 900
# What to ask KiCad for so that it makes what dittotrace-bench's Exports.kt makes, by the name of the folder there.
KINDS = {
    "gerbers": ["pcb export gerbers --no-protel-ext -o {folder}/"],
    "old": [
        "pcb export gerbers --precision 5 --no-x2 --no-netlist --disable-aperture-macros --use-drill-file-origin --exclude-value "
        "--subtract-soldermask --cl Edge.Cuts -o {folder}/"
    ],
    "drills": ["pcb export drill --excellon-separate-th --generate-map --map-format gerberx2 --generate-report -o {folder}/"],
    "inches": [
        "pcb export drill -u in --excellon-zeros-format suppresstrailing --excellon-mirror-y --excellon-oval-format route "
        "--drill-origin plot -o {folder}/"
    ],
    "drawn": ["pcb export drill --format gerber --generate-tenting -o {folder}/"],
    "places": [
        "pcb export pos --format csv --units mm -o {folder}/{name}-all-pos.csv",
        "pcb export pos --format ascii --units in --smd-only --exclude-dnp -o {folder}/{name}-all.pos",
        "pcb export pos --format gerber --side front --gerber-board-edge -o {folder}/{name}-pnp_top.gbr",
        "pcb export pos --format gerber --side back --gerber-board-edge -o {folder}/{name}-pnp_bottom.gbr",
    ],
    "nets": ["pcb export ipcd356 -o {folder}/{name}.d356"],
    "ipc": ["pcb export ipc2581 -o {folder}/{name}.xml"],
    "ipcb": ["pcb export ipc2581 --version B --units in -o {folder}/{name}.xml"],
    "parts": [
        "sch export bom -o {folder}/each.csv",
        "sch export bom --fields Reference,Value,Footprint,${{QUANTITY}},${{EXCLUDE_FROM_SIM}},${{ITEM_NUMBER}} "
        "--group-by Value,Footprint --sort-field Value -o {folder}/alike.csv",
    ],
}
# Who made a file and when.
STAMPS = re.compile(
    r"GenerationSoftware|CreationDate|Created by|^; DRILL file|Drill report for|[Cc]reated on|Printed by|\"(Vendor|Application|Version)\""
)
# Where KiCad's files are known to be wrong in the same way each time, as parity/differences.tsv says, and what is right.
KNOWN = {"%TF,FileFunction": "%TF.FileFunction", " holes))": " holes)", " hole))": " hole)", "\\u005Cu": "\\u"}
# Files say by this that they fit over each other. The kernel names the point they count from where KiCad does not.
ORIGIN = re.compile(r"TF\.SameCoordinates|'\.SameCoordinates")
# The elements of an IPC-2581 file that only hold others together.
HOLDERS = {"IPC-2581", "Content", "Ecad", "CadData", "Step", "LayerFeature", "Bom", "Avl", "LogisticHeader", "PhyNetGroup", "Package"}
# Packages are numbered in the order that they are met.
NUMBER = re.compile(r"_\d+$")
# Those whose parts may come in any order.
GROUPS = {"UserSpecial", "Features", "Set"}
MAKERS = {"HistoryRecord", "LogisticHeader", "AvlHeader"}


def ask(board, target, kind, cli, variables):
    """Leaves in the folder [target] what KiCad exports of [board]."""
    shutil.rmtree(target, ignore_errors=True)
    target.mkdir(parents=True)
    for words in KINDS[kind]:
        filled = [word.format(folder=target, name=board.stem) for word in words.split()]
        command = [cli, *filled, board.with_suffix(".kicad_" + filled[0])]
        asked = subprocess.run(command, env=variables, timeout=SECONDS, capture_output=True, text=True, check=False)
        if asked.returncode:
            (target / "failure").write_text(asked.stdout + asked.stderr)


def is_made(board, kind):
    """Whether there is what files of a [kind] are made from: some need the schematic of the [board]."""
    return board.with_suffix(".kicad_" + KINDS[kind][0].split()[0]).exists()


def read(file):
    text = file.read_text(errors="replace").replace("\r", "")
    for wrong, right in KNOWN.items():
        text = text.replace(wrong, right)
    return text


def lines(text):
    return collections.Counter(line for line in text.split("\n") if not STAMPS.search(line) and not ORIGIN.search(line))


def plain_tag(element):
    return element.tag.rpartition("}")[2]


def plain_value(name, text):
    if name == "packageRef":
        return NUMBER.sub("", text)
    try:
        return round(float(text), 4) + 0.0
    except ValueError:
        return text


def from_least(parts):
    """The [parts] of a polygon, its corners from the least on, as it may begin at any."""
    corners = [part[1] for part in parts if part[0] in ("PolyBegin", "PolyStepSegment")]
    if len(corners) < 2 or corners[0] != corners[-1] or any(part[0] == "PolyStepCurve" for part in parts):
        return parts
    start = corners.index(min(corners))
    return [("corners", *corners[start:-1], *corners[:start])] + parts[len(corners) :]


def tree_objects(text):
    """What an IPC-2581 file says, with what it gives by a name in a dictionary put in place, as the names are free."""
    root = ElementTree.fromstring(text)
    entries, stacks = {}, {}
    for element in root.iter():
        if plain_tag(element) == "PadStackDef":
            stacks[element.get("name")] = element
        elif plain_tag(element).startswith("Entry") and len(element):
            entries[element.get("id")] = element[0]

    def whole(element, stack=False):
        tag = plain_tag(element)
        if tag.endswith("Ref") and element.get("id") in entries:
            return whole(entries[element.get("id")], stack)
        if tag == "UserSpecial" and len(element) == 1:
            return whole(element[0], stack)
        own = {name: plain_value(name, value) for name, value in element.attrib.items()}
        if tag in ("PadStackDef", "Hole"):
            own.pop("name", None)
        for name in {"padstackDefRef", "geometry"} & own.keys():
            own[name] = whole(stacks[own[name]], True) if own[name] in stacks else own[name]
        # KiCad writes the round copper of pad stacks as a ring, though it means a disc.
        parts = [] if stack and tag == "Circle" else [whole(child, stack) for child in element]
        if tag in ("Polygon", "Cutout"):
            parts = from_least(parts)
        # What lies beside each other on a layer may come in any order.
        return tag, tuple(sorted(own.items(), key=str)), tuple(sorted(parts, key=str) if tag in GROUPS else parts)

    found = collections.Counter()

    def walk(element, path):
        tag = plain_tag(element)
        if tag in MAKERS or tag == "PadStackDef" or tag.startswith("Dictionary"):
            return
        if tag not in HOLDERS:
            found[(*path, whole(element))] += 1
            return
        names = [value for name, value in sorted(element.attrib.items())]
        here = (*path, tag, *([NUMBER.sub("", name) for name in names] if tag == "Package" else names))
        found[here] += 1
        for child in element:
            walk(child, here)

    walk(root, ())
    return found


def contents(file):
    """What the [file] says, each with how often it does."""
    text = read(file)
    if "%FS" in text:
        found = gerber_objects.objects(text)
        return collections.Counter({key: count for key, count in found.items() if not STAMPS.search(str(key)) and not ORIGIN.search(str(key))})
    return tree_objects(text) if file.suffix == ".xml" else lines(text)


def differences(ours, theirs):
    """For each file that is not the same in both folders: its name, and what only the kernel and only KiCad has."""
    names = sorted({file.name for folder in (ours, theirs) for file in folder.iterdir()})
    for name in names:
        files = [folder / name for folder in (ours, theirs)]
        if not all(file.exists() for file in files):
            missing = [collections.Counter({"file": int(file.exists())}) for file in files]
            yield name, missing[0] - missing[1], missing[1] - missing[0]
        elif lines(read(files[0])) != lines(read(files[1])):
            own, other = (contents(file) for file in files)
            if own != other:
                yield name, own - other, other - own


def result(ours, theirs, kind):
    """How the files of a [kind] compare, in a word."""
    if (ours / "failure").exists():
        return "the kernel failed"
    if (theirs / kind / "failure").exists():
        return "KiCad gives none"
    found = list(differences(ours / kind, theirs / kind))
    if not found:
        return "same"
    fewer, more = (sum(sum(side[which].values()) for side in found) for which in (2, 1))
    return f"{len(found)} files differ, {fewer} objects only KiCad's, {more} only the kernel's"
