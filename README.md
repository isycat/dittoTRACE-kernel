# dittoTRACE kernel

The design kernel of dittoTRACE, the ditto. project's PCB design tool: schematics, boards, connectivity, zone fills,
electrical and design rule checks, and routing. It is Kotlin Multiplatform with no native library underneath, and builds
for Kotlin/Native (Linux, Windows, macOS), Wasm and the JVM from one source.

It is a port of KiCad's design kernel, not an application: it has no user interface, draws nothing, and reads and writes
KiCad's files in modules beside it. dittoTRACE is not KiCad and is not made or endorsed by the KiCad project.

| Module | Holds |
| --- | --- |
| `dittotrace-maths` | Rounding, 128-bit integers, and the trigonometry KiCad rounds, with the same bits on every target |
| `dittotrace-geometry` | Points to polygon sets: shapes, collisions, clipping, offsets, triangles, hulls and box indexes |
| `dittotrace-syntax` | The bracketed syntax of KiCad's files: bytes to tokens and back, and exact numbers |
| `dittotrace-yaml` | The YAML that dittoTRACE's own files are written in, and the lines of words and numbers in it |
| `dittotrace-model` | What boards and schematics share: tables of items, snapshots, undo, ids, layers, names and values |
| `dittotrace-strokefont` | The outlines of KiCad's stroke font, one glyph for each character |
| `dittotrace-outlinefont` | Text drawn with TrueType and OpenType fonts that the program hands over as files: their outlines, and the rules for ligatures, kerning, accents and joined scripts |
| `dittotrace-drawing` | Text and shapes as they are drawn: fonts, markup, line breaks, line endings, hatching, hit tests |
| `dittotrace-drawing-files` | Drawings of others as shapes: DXF and SVG as outlines or filled, and pictures traced into filled shapes |
| `dittotrace-expressions` | The `${variables}` and `@{expressions}` in texts |
| `dittotrace-schematic` | The schematic: symbols, pins, wires, labels, sheets, tables, and the symbols of libraries |
| `dittotrace-schematic-connectivity` | The nets and buses of a schematic, kept up to date through edits, and which nets an edit would join |
| `dittotrace-schematic-checks` | The electrical and other checks of a schematic; after an edit only what it can change is checked again |
| `dittotrace-schematic-editing` | Edits of a schematic that are more than changing an item: numbering its symbols, with one number for copies of a sheet where suffixes tell them apart, tidying wires and junctions, placing fields, moving things with the wires at them, copying and pasting, aligning, variants, keeping the units of a part alike, updating symbols from their libraries, edits of the libraries themselves, finding and replacing texts, and finding what is like a chosen item, finished blocks kept in step with their library |
| `dittotrace-netlist` | The parts of a schematic with the nets between their pads, for lists of parts and for boards |
| `dittotrace-netlist-files` | Netlists as KiCad, PADS, Cadstar, OrCAD PCB II and Allegro read them, and as XML |
| `dittotrace-simulation` | Simulation models of parts, and the SPICE libraries that hold them. It does not simulate |
| `dittotrace-schematic-view` | Where everything on a sheet is, what is under a point or in a box, and what each item is drawn from |
| `dittotrace-schematic-simulation` | The circuit that a schematic describes, written for SPICE, and fields for simulation from older versions of KiCad |
| `dittotrace-nets` | Net classes, and the nets that bus names spell out |
| `dittotrace-packing` | Zstandard and DEFLATE packing, ZIP files, and the check sums of embedded files |
| `dittotrace-barcode` | QR, Micro QR, Data Matrix, Code 39 and Code 128 codes as grids of modules |
| `dittotrace-board` | The board: footprints, pads, tracks, vias, zones, drawings, tables, layers and what they are made of |
| `dittotrace-board-connectivity` | What the copper of a board joins, the shortest lines still to be routed, loose ends and islands, kept up to date through edits |
| `dittotrace-board-view` | What everything on a board covers, layer by layer: shapes, texts, courtyards, the outline, and what is at a point or in an area, and what of that a click picks |
| `dittotrace-board-rules` | Design rules: conditions and rule files, the rules that follow from settings and net classes, what they come to for two items, and why |
| `dittotrace-board-project` | A board opened with its project: net classes, rule settings, component classes and the rule file |
| `dittotrace-board-zones` | The copper of zones: fills with thermal spokes, hatches and thieving patterns, priorities by what zones are for, and teardrops |
| `dittotrace-board-lengths` | How long nets and net chains are, along tracks, vias, pads and the resistors between, with the delay of each part, and a list of all nets with what is still to be routed |
| `dittotrace-routing` | The router: single tracks, pairs and several tracks at once that go around or shove what is in the way, dragging, length tuning, spreading, and leading the pads of a part to vias |
| `dittotrace-autorouting` | Routes a whole board, chosen nets or an area by itself: all nets at once, on all layers, with few vias, with those that are there already where they help, and with pairs, away from the edge also where rules do not ask for it, tracks as long as rules want them where that finds room, and vias into copper of zones that tracks cut off. It breaks no rule to finish a net, lists what rules are broken still, and says why a net stays open, for certain where it can be shown that there is no way |
| `dittotrace-board-generators` | Vias and tracks made from a few values and made anew when those change: via stacks, via stitching and tuning patterns, and nets matched to one length |
| `dittotrace-board-checks` | Design rule checks of a whole board, and of what an edit changed |
| `dittotrace-board-fixes` | Fixes for what the checks find: sizes set right, tracks, vias, texts and parts moved apart, loose ends taken away, each tried and checked before it is offered |
| `dittotrace-board-tables` | Tables on a board that follow it: the drill chart and the layers of the stack, and the marks of a drill map |
| `dittotrace-board-editing` | Changes to a board as a whole: footprints exchanged for others and laid over their pads, variants, corners and areas of shapes, mirror images, properties copied from item to item, loose shapes joined, arrays, tracks, shapes and pads cleaned up, items aligned, spread and swapped, nets of pads and gates swapped, corners of tracks rounded, footprints renumbered, lines made into polygons, zones and tracks and back, pieces that are copied or pasted, texts found and replaced, and what is like a chosen item; the stack of layers changed as a whole, from presets of makers or of one's own; commands for these and for adding, changing, deleting, moving, turning and flipping, which can be undone |
| `dittotrace-solver` | Finds numbers that meet a system of geometric relations, and says which of them contradict or repeat others |
| `dittotrace-snapping` | Finds what a dragged point or box can snap to, as curves, crossings, tangents, alignments and equal gaps, and the best place that meets several of them at once |
| `dittotrace-board-snapping` | Finds what a point that is moved on a board snaps to: points and lines of items and their extensions, local grids, angles and guides; and what a dragged item is best held by |
| `dittotrace-schematic-snapping` | Finds what a point that is moved on a sheet snaps to: pins, ends of wires, points and lines of shapes and their extensions, angles and guides; and what a dragged item is best held by |
| `dittotrace-handles` | The corners, sides and other handles that shapes are changed by |
| `dittotrace-board-handles` | Changes items of a board by their corners, sides and other handles, with what constraints tie to them, and drags whole blocks with the lines that join them and their tracks |
| `dittotrace-board-channels` | Repeats the layout of one part of a board on others with the same circuit: finds matching circuits, areas and groups of channels, keeps linked channels alike, applies the layout of design blocks, and finished blocks laid out with their tracks |
| `dittotrace-board-placement` | Finds places on a board for footprints that have none yet, close to what they connect to |
| `dittotrace-board-constraints` | Geometric constraints between the shapes of a board: met again after each change and drag, and checked for contradictions |
| `dittotrace-board-sync` | A board and its schematic kept in step: what differs, the board updated from a netlist, and the schematic updated from its board; also for boards that have only a part of the design or are laid out for one variant, and with each change to be chosen by itself |
| `dittotrace-project` | A whole project: one schematic with any number of boards, saved as a directory or as one file. See [docs/file-format.md](docs/file-format.md) |
| `dittotrace-work` | Work spread over threads with results that do not depend on how, a sign to stop it, and word of how far it is |
| `dittotrace-files` | What KiCad's board and schematic files have in common, and settings kept as presets |
| `dittotrace-gerber` | Gerber files, object by object: apertures, regions and what each object is |
| `dittotrace-board-fabrication` | The files a board is made from: Gerber files of its layers with their job file, drill files with maps and reports, placement files, IPC-2581 files with the whole board, IPC-D-356 files with the nets for the electrical test, PDF files of layers, holes and what the board is made of, and STEP files of the board with its parts |
| `dittotrace-pdf` | PDF files as they are written: lines, areas, pictures, texts that can be searched, links and bookmarks |
| `dittotrace-schematic-pdf` | A schematic as a PDF file, to read, to send and to print |
| `dittotrace-parts-list` | The parts of a design as a list to buy and fit them by, as text and as a workbook, and in the form that assembly houses ask for |
| `dittotrace-parts-catalogue` | Parts that a supplier sells, with stock and prices: searched, matched with the symbols and footprints of libraries, and held against the parts of a design before it is ordered. See [docs/manufacturer-parts.md](docs/manufacturer-parts.md) |
| `dittotrace-step` | STEP files as they are written: solids with exact faces, parts taken from other STEP files as they are, their colours, and assemblies of both |
| `dittotrace-export` | All files that a design is made from as one set, planned first and then made with word of each file, and packed into one ZIP file. Presets keep all settings of an export, for a maker or of one's own |
| `dittotrace-library-search` | One search over the symbols, footprints and finished blocks of all libraries, best finds first, and the footprints that suit a symbol |
| `dittotrace-footprints` | Making footprints from the dimensions in a datasheet as IPC-7351 asks for, with outlines, names and usual parts to start from; changing rows of pads, numbers and outlines as a whole |
| `dittotrace-footprint-checks` | Checking a footprint on its own, before it is on a board, against the rules of a board and the pins of its symbol, with fixes for what is found |
| `dittotrace-footprint-libraries` | Folders of footprints as KiCad keeps them: opening, adding, renaming, changing many at once, and saving only the files that changed |
| `dittotrace-schematic-files` | KiCad's schematic and symbol library files, read and written |
| `dittotrace-board-files` | KiCad's board and footprint files, read and written |
| `dittotrace-drawing-format` | How drawings, texts, colours, paper sizes and carried files are written in dittoTRACE's own format, for boards and sheets |
| `dittotrace-settings-format` | What projects and boards are set to, in dittoTRACE's own format: net classes, sizes, checks, rules and the rest that KiCad keeps in its project and rule files |
| `dittotrace-schematic-format` | Schematics in dittoTRACE's own format: the files of their sheets, and the symbol files that these name |
| `dittotrace-board-format` | Boards in dittoTRACE's own format, read and written, with the footprint files and the filled copper beside them |
| `dittotrace-testkit` | For tests only: KiCad's own test files, fetched at the pinned commit |
| `dittotrace-bench` | Times what users wait for, on five of KiCad's designs from small to very large |

## Working on it

| Job | Command |
| --- | --- |
| Tests on Linux native | `./gradlew nativeTests` |
| Tests on the JVM | `./gradlew jvmTests` |
| Tests in Wasm, on V8 | `./gradlew wasmTests` |
| Lint | `./gradlew lint` |
| All of it, before a push | `tools/check.sh` |
| Times on the JVM, of all or of what is named | `./gradlew :dittotrace-bench:jvmBench "-Pbench=video,zone fill"` |
| Boards routed again from nothing, and what a check finds then | `./gradlew :dittotrace-bench:jvmBench "-Pbench=auto,video"`, with `vias,` before the name to leave the vias where they are and `to=<folder>,` to write what comes of it |
| The same on Linux native | `./gradlew :dittotrace-bench:linkReleaseExecutableLinuxX64`, then run the program it makes |
| A `kicad-cli` to compare with, once | `tools/build-kicad.sh <folder>` |
| Results held against KiCad's | `tools/compare-with-kicad.py results <kicad-cli> <checkout>` |
| Files for making boards held against KiCad's | `tools/compare-with-kicad.py exports <kicad-cli> <checkout>` |
| Times next to KiCad's | `tools/compare-with-kicad.py times <kicad-cli> <checkout> video "zone fill"` |

- `upstream/PIN` names the KiCad commit the port follows, and `upstream/port-map.tsv` says which file each Kotlin file
  came from. `tools/upstream-changes.py <checkout>` lists which of those files KiCad has changed since.
- `tools/records.py` writes the licence record and `parity/tests.tsv`, which has a row for each of KiCad's tests and says
  whether it is ported.
- Results equal KiCad's wherever KiCad's are the same on every run. An intended difference is listed in
  `parity/differences.tsv` with its test. `parity/compared.tsv` has what `tools/compare-with-kicad.py` found on 176 of
  KiCad's designs.

A native program that opens large designs should raise `GC.minHeapBytes` and turn `GC.pauseOnTargetHeapOverflow` off, as
`dittotrace-bench` does: Kotlin/Native's own choice is so small that it collects garbage all the time and stops all threads for it.

## Licence

New code is AGPL-3.0-or-later. Ported code stays under the licence of its source, GPL-3.0-or-later or GPL-2.0-or-later
for KiCad's. `REUSE.toml` states the licence and copyright holders of every file, and `LICENSES` holds the texts. The KiCad developers it
speaks of are in [their list of authors](https://gitlab.com/kicad/code/kicad/-/blob/a4429efdb062ab35b4b6c2e3b5d64e8c45832588/AUTHORS.txt).
