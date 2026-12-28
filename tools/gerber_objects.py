"""Takes Gerber files apart into what they draw, so that two can be compared whose apertures are numbered or ordered otherwise."""
import collections
import re

COMMAND = re.compile(r"%([^%]*)%|([^*%]*)\*")
WORD = re.compile(r"([XYIJDG])([+-]?\d+)")
ESCAPED = re.compile(r"\\u([0-9A-Fa-f]{4})")
APERTURE = re.compile(r"ADD(\d+)([^,]*),?(.*)", re.S)


class Reader:
    """Goes through a file and counts the objects in it."""

    def __init__(self):
        self.objects = collections.Counter()
        self.macros = {}
        self.apertures = {}
        self.attributes = {}
        self.of_apertures = {}
        self.state = {"X": 0, "Y": 0}
        self.aperture = self.mode = self.contour = None
        self.polarity = "D"

    def extended(self, text):
        parts = [part for part in text.replace("\n", "").replace("\r", "").split("*") if part]
        if parts[0].startswith("AM"):
            self.macros[parts[0][2:]] = "*".join(part for part in parts[1:] if not part.startswith("0 "))
            return
        for part in parts:
            self.statement(part)

    def statement(self, part):
        kind = part[:2]
        if kind == "AD":
            number, name, sizes = APERTURE.match(part).groups()
            values = tuple(float(size) for size in sizes.split("X") if size)
            self.apertures[number] = (self.macros.get(name, name), values, tuple(sorted(self.of_apertures.items())))
        elif kind == "LP":
            self.polarity = part[2:]
        elif kind in ("TA", "TO"):
            name, _, value = part[2:].partition(",")
            value = ESCAPED.sub(lambda code: chr(int(code[1], 16)), value)
            (self.of_apertures if kind == "TA" else self.attributes)[name] = value
        elif kind == "TD":
            for held in (self.of_apertures, self.attributes):
                held.pop(part[2:], None) if part[2:] else held.clear()
        elif kind == "TF":
            self.objects["file", part[2:]] += 1
        elif kind in ("FS", "MO"):
            self.objects["format", part] += 1

    def word(self, text):
        if text.startswith("G04"):
            # Attributes of files without extensions are in remarks.
            text = text[3:].strip()
            if text.startswith("#@! "):
                self.statement(text[4:])
            return
        values = {letter: int(number) for letter, number in WORD.findall(text)}
        code = values.get("G")
        if code in (1, 2, 3):
            self.mode = code
        elif code == 36:
            self.contour = []
        elif code == 37:
            self.close()
            self.contour = None
        if values.get("D", 0) >= 10:
            self.aperture = self.apertures[str(values["D"])]
        elif "D" in values:
            self.operation(values)

    def operation(self, values):
        start = self.state["X"], self.state["Y"]
        self.state.update((axis, values[axis]) for axis in "XY" if axis in values)
        end = self.state["X"], self.state["Y"]
        middle = (values.get("I", 0), values.get("J", 0)) if self.mode in (2, 3) else None
        if self.contour is not None:
            if values["D"] == 2:
                self.close()
            self.contour.append((end, middle and (self.mode, middle)))
        elif values["D"] == 1:
            way = (min(start, end), max(start, end)) if middle is None else (start, end, self.mode, middle)
            self.count("line", self.aperture, way)
        elif values["D"] == 3:
            self.count("flash", self.aperture, end)

    def close(self):
        if self.contour:
            self.count("region", None, tuple(self.contour))
        self.contour = [] if self.contour is not None else None

    def count(self, kind, aperture, place):
        self.objects[kind, self.polarity, aperture, place, tuple(sorted(self.attributes.items()))] += 1


def objects(text):
    """All that the file with this text draws or says, each with how often it does."""
    reader = Reader()
    for extended, word in COMMAND.findall(text.replace("\n", "").replace("\r", "")):
        reader.extended(extended) if extended else reader.word(word)
    return reader.objects
