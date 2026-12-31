#!/usr/bin/env python3
"""Writes MathsTables.kt from the lookup tables of glibc's double-precision maths routines.

Usage: python3 -I tools/generate-maths-tables.py <glibc-2.39>/sysdeps/ieee754/dbl-64 <MathsTables.kt>
"""
import re
import struct
import sys

PER_LINE = 5


def words(path):
    """The doubles of a table's big-endian half: pairs of 32-bit words, the high one first."""
    text = open(path).read()
    start = text.index("#ifdef BIG_ENDI")
    end = text.index("LITTLE_ENDI", start)
    body = re.sub(r"/\*.*?\*/", "", text[start:end], flags=re.S)
    found = [int(word, 16) for word in re.findall(r"0[xX]([0-9a-fA-F]{8})", body)]
    return [struct.unpack(">d", struct.pack(">II", *found[i:i + 2]))[0] for i in range(0, len(found), 2)]


def decimals(path):
    text = re.sub(r"/\*.*?\*/", "", open(path).read(), flags=re.S)
    return [float(number) for number in re.findall(r"[-+]?\d+\.\d*(?:[eE][-+]?\d+)?", text)]


def literal(value):
    text = repr(value).replace("e+", "E").replace("e", "E")
    return text if "." in text or "E" not in text else text.replace("E", ".0E")


def table(name, doc, values):
    lines = [", ".join(literal(v) for v in values[i:i + PER_LINE]) for i in range(0, len(values), PER_LINE)]
    return f"/** {doc} */\ninternal val {name}: DoubleArray = doubleArrayOf(\n" + "".join(f"    {line},\n" for line in lines) + ")\n"


def main(source, target):
    sincos = words(f"{source}/sincostab.c")
    arctangent = words(f"{source}/uatan.tbl")
    tangent = words(f"{source}/utan.tbl")
    arcsine = words(f"{source}/asincos.tbl")
    roots = decimals(f"{source}/root.tbl")
    assert (len(sincos), len(arctangent), len(tangent), len(arcsine), len(roots)) == (440, 241 * 7, 186 * 4, 2568, 128), (
        len(sincos), len(arctangent), len(tangent), len(arcsine), len(roots))
    parts = [
        "package dittotrace.maths\n",
        table("SINE_TABLE", "Sine and cosine at multiples of 1/128, each as a double and its remainder: 4 values a step.", sincos),
        table("ARCTANGENT_TABLE", "Points between 1/16 and 1, and the arctangent's polynomial about each: 7 values a step.", arctangent),
        table(
            "TANGENT_TABLE", "Points between 1/16 and 0.787, with the tangent and cotangent at each: 3 values a step.",
            [v for i, v in enumerate(tangent) if i % 4 != 3],
        ),
        table("ARCSINE_TABLE", "Points between 1/8 and 31/32, and the arcsine's polynomial about each.", arcsine),
        table("INVERSE_ROOT_TABLE", "First estimates of the inverse square root over two octaves.", roots),
    ]
    open(target, "w").write("\n".join(parts))


main(*sys.argv[1:])
