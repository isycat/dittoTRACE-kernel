# The file format

A project is one schematic and any number of boards that are laid out for it. It is saved in one of two ways:

- as a **directory** of text files, which suits Git: moving a part changes one line, and nothing that can be worked out is in there;
- as one **file**, `<name>.dittotrace`: a ZIP file of exactly what the directory holds, with the cache. The same project always comes to
  the same bytes. The cache is stored in it as it is, and everything else is packed.

Either can be made from the other without loss. The first bytes tell them apart: a ZIP file starts with `PK`, a project's own file in a
directory with `format: dittotrace`.

Files are read and written by `dittotrace-project`, and by the modules whose names end in `-format`. KiCad's projects are opened and
written too, see [KiCad](#kicad).

```
amp/
  project.dittotrace          what the project is: its schematic, its boards, and what these share
  schematic/amp.dittotrace    a sheet; other sheets are beside it or in folders below
  boards/main.dittotrace      a board
  boards/pocket.dittotrace
  boards/pocket.fill          its copper, for a board that is locked
  parts/
    footprints/c-0603-1608metric_92ae.kicad_mod
    symbols/r_31f0.kicad_sym
    models/                   3D models of parts
  libraries/                  the user's own libraries, which are never touched
  files/                      pictures and other files that sheets, boards and the project carry
  .cache/
    .gitignore                holds *, so that the cache stays out of Git
    main.copper               the filled copper of a board
    save                      whether the last save is complete
```

Only in `parts/`, `schematic/` and `.cache/` are files taken away that nothing uses any more. Paths have `/` between their steps and never
lead out of the project. Two paths that differ only in capitals are refused, as not every system can hold both, and so are names that one
of the systems does not allow. When a directory is saved, only files whose bytes changed are written, each beside the old one, which it
then replaces.

## How the files are written

They are YAML, and any YAML reader opens them. dittoTRACE itself reads and writes a part of YAML only: maps, lists, texts on one line with
quotes where they need them, and lists of texts in `[ ]` on one line. There are no comments, anchors or tags.

```
- part: C1
  symbol: /00000000-0000-0000-0000-0000442a5056
  footprint: cp-axial-l18-0mm-d6-5mm-p25-00mm-horizontal_dd0a
  at: 110.49,78.867 turned 180
  fields:
    Value: 100µF
  pads:
    1: VCC
    2: GND
```

- **Lines.** What has a place or a size is said in one line of words and numbers, such as `via 102,124.5 0.6 hole 0.3`. What always has to
  be there comes first. Words follow, each at most once: written in the order given below, read in any. In what follows, `[ ]` is around
  what can be missing, and `|` between words of which one is chosen.
- **What is usual is left out.** A line or a key that is missing stands for the usual value, which is 0, nothing or no where no other is
  given below.
- **Names and texts** are never in such a line, but values of keys of their own.
- **Lengths** are in millimetres, **angles** in degrees against the clock, and a **place** is `x,y` without a space, with y growing
  downwards. Numbers have as few digits as say them exactly.
- **Colours** are `rrggbbaa` in lines, or `parts` and four numbers from 0 to 1 where eight digits can't say them, and `'#rrggbbaa'` where
  they are the value of a key.
- **Flags** as values of keys are `true` or `false`. In lines the word alone says yes; the few that differ from a usual value that can be
  either have `yes` or `no` after them.
- **Order.** Every list and map is written in a fixed order, by names or places and never by ids, so that the same content gives the same
  bytes, and two branches that add different things rarely touch the same line. Where an order means something, as with boards or net
  class patterns, it is kept.
- **Bytes.** UTF-8 without a mark, and lines end in LF. Files with a mark or with CRLF are read all the same, and mean the same to the
  cache.
- **Notes.** What users say about an item in properties of their own is under its key `notes`. A line that needs notes stands under
  `line`:

```
- line: via 102,124.5 0.6 hole 0.3
  notes:
    Reviewed: 'yes'
```

What is not known is refused, with the file, the line and what could be there. So is a key that is there twice, except for a net under
`tracks`. The marks that Git leaves where a merge needs a person are named as such.

### Every file starts with

| Key | Says |
| --- | --- |
| `format` | `dittotrace` |
| `version` | The version of the format, see below |
| `kind` | `project`, `sheet` or `board` |

### Versions

A file gets the lowest version that can hold what it says, so a newer dittoTRACE can add things without shutting older ones out of files
that don't use them. A file of a version that is not known is refused, and is never opened in part.

| Version | Adds |
| --- | --- |
| 1 | All that is written here, but for what the next one adds |
| 2 | `was` in a part of a board; `own nets`, `removed here` and `never matched` in a board |
| 3 | The words of net classes in a board that begin with `equal` |

Words are never given another meaning. Something new takes the next number, and a row in this table.

### Which item is which

Most items have no id in the files. One is written only where something else names the item: a group, a constraint, an accepted fault, the
end of a chain. But for those below, all others get theirs from what they are and where, by a rule that gives the same on every computer
and can't change.

- A **part** is known by the path to its symbol, as `symbol`. It has an `id` of its own if it has no symbol, if another part has the same,
  or if something names it.
- A **via** has the `id` of its line, so that one that was moved can be told from one that was put in its place. A line without an `id`
  stands for the id that follows from the net, the place and the layers of the via.
- **Symbols and sheets** always have an id, as the paths to them are made of these.
- What is **in a part** is named `<id of the part>/<id of the item>`.

A **net** of a board is known by its name within the file. From one file to another it is known by the pins that it joins, and never by its name.

## The project

`project.dittotrace` holds what the schematic and all boards have in common.

| Key | Says |
| --- | --- |
| `name` | What the project is called |
| `schematic` | The path of the sheet at the top. Where there are several, or it has a name or page of its own, a list of `file`, `name`, `page` and `id`. Missing where there is no schematic |
| `boards` | The boards, in the order in which they are shown |
| `text variables` | Texts by name, for `${NAME}` in texts |
| `net classes` | A line for each class, see below |
| `nets in classes` | A list of `pattern: class`. The first class of a net that says something about a value counts |
| `classes by labels` | The classes that labels of the schematic give to nets. They are worked out anew when the project is opened or the schematic changes |
| `net colors` | Colours by net |
| `chain classes`, `chain net classes` | The class of each chain of nets, and the net class for each such class |
| `component classes` | A list of `class` and its `parts`, each by one of `reference`, `footprint`, `side`, `turned`, `field` (with `is`), `sheet` or `condition`; `needs all: true` where all must hold. An item `by sheet: true` makes a class of each sheet |
| `numbering`, `sheets look`, `same symbol` | Settings, see below |
| `schematic checks` | `ignore`, `warning` or `error` for each check that is not as usual |
| `pins together` | For a type of pin, what comes of others on its net: `fine`, `warning` or `error`, where that is not as usual |
| `field names` | Fields that every symbol can have: `field`, and `link: true`, `shown: true` |
| `variants` | The variants of the design, and what each is for |
| `bus names` | The nets of each bus that has a name. `bus names in sheets: true` in projects of older versions, whose sheets have them |
| `used references` | References that were given at some time |
| `libraries` | Libraries that the project adds, in `symbols`, `footprints` and `design blocks`: `name`, `at`, and where needed `type` (usually KiCad), `options`, `description`, `off`, `hidden` |
| `chains` | Chains of nets: `name`, `from` and `to` with the `symbol`, `pin`, `id` and `sheet` of an end, `net class`, `color`, `nets` |
| `carries fonts`, `files` | Whether fonts go with the project, and the files that go with it: `file`, its name in `files/`, with `name` and `kind` where these do not follow from that |
| `attached` | Files that belong to the project though nothing in it names them |
| `accepted` | Faults of the schematic that are accepted: `fault`, `at`, `items`, `on` (the sheet), `items on` (their sheets), `text`, `note` |
| `kicad settings` | What a project file of KiCad says that there are no words for here. It goes back into the files for KiCad |

| Key of a board | Says |
| --- | --- |
| `name`, `file` | What the board is called, and its path |
| `variant` | The variant of the design that it is laid out for. Without it, it is for all that have no board of their own |
| `leaves out` | The parts that are not on it on purpose, by the paths to their symbols |
| `locked` | `true` for a board that stays as it is, such as one that has been made |

A net class says here how its wires and nets look, and in the file of a board how wide its tracks are there:

```
net classes:
  Power: priority 2 wire 0.1524 bus 0.3048 style solid
```

`[priority whole number] [wire length] [bus length] [style usual|solid|dashed|dotted|dash-dot|dash-dot-dot] [color colour] [board-color
colour]`

`numbering`, how new parts get their references:

| Key | Is | Usually |
| --- | --- | --- |
| `order` | `across` or `down` | `across` |
| `start` | `after-first`, `sheet-hundreds` or `sheet-thousands` | `after-first` |
| `first` | The number to start after | 0 |
| `takes free ones` | Whether numbers are used again | true |
| `sheets have suffixes` | Whether copies of a sheet have the same numbers with suffixes | false |
| `before unit` | The character between the number and the unit, 0 for none | 0 |
| `first unit` | The character of the first unit | 65 |

`sheets look`, how sheets are drawn:

| Key | Is | Usually |
| --- | --- | --- |
| `line` | How wide lines are | 0.1524 |
| `text offset`, `label margin` | How far texts and labels keep from lines, as a part of their size | 0.15, 0.375 |
| `pin marks` | The size of the marks at pins | 0.635 |
| `dots`, `hops` | The sizes of junctions and of hops over wires, as a place in a list | 3, 0 |
| `marks not fitted` | Whether parts that are not fitted are crossed out | true |
| `dash`, `gap` | Dashes and the gaps between, in widths of the line | 12, 3 |
| `before pages`, `after pages` | What is around the list of pages at a global label | `[`, `]` |
| `own page`, `short page lists` | Whether the list has the label's own page, and is short | true, false |
| `grid` | The grid that pins and wires are on | 1.27 |

`same symbol`, what is looked at when a symbol is held against its library: `missing fields`, `texts of fields`, `other uses of pins`,
`left out of boards` and `left out of placement`, which usually are true, and `extra fields`, `hidden fields`, `looks of fields`,
`places of fields`, `hidden pin texts`, `not fitted` and `left out of parts lists`, which usually are false.

## Texts, lines and shapes

Sheets and boards have these in common. What follows calls them *look of a text*, *stroke* and *fill*.

**Look of a text:** `[turned degrees] [size length] [sized x,y] [thickness length] [spacing number] [left] [right] [top] [bottom] [bold]
[italic] [mirrored] [one-line] [upright] [color colour]`

| Word | Says |
| --- | --- |
| `size`, `sized` | How wide and high letters are: one length, or width and height. Usually 1.27 on sheets and 1 on boards |
| `thickness` | How thick their lines are. Usually 0 on sheets, which takes it from the size, and 0.15 on boards |
| `spacing` | The space between rows, as a part of the usual one. Usually 1 |
| `left`, `right`, `top`, `bottom` | The side of the text that its place is at. Usually its middle |
| `one-line` | It is one row, and no longer text can be broken into several |
| `upright` | It is turned so that it can be read. Where that is usual, `turns-over` says that it is not |

Keys beside a text are `font`, for one that is not the usual stroke font, and `link`.

**Stroke:** `[width length] [style default|solid|dash|dot|dash-dot|dash-dot-dot] [color colour]`. Usually 0 wide, `default` on sheets and
`solid` on boards. Lines around a box say the same as `border-width`, `border-style` and `border-color`.

**Fill:** `[filled] [fill background|color|hatch|reverse-hatch|cross-hatch] [fill-color colour]`. `filled` is in the colour of the
outline.

**Shapes** start with what they are, and go on with the rest that it needs, a stroke, a fill, and for open ones what their ends are:

| Shape | Then |
| --- | --- |
| `line` | `x,y x,y` |
| `rectangle` | `x,y x,y [corners length]`, two corners and how round all are |
| `circle` | `x,y [radius length] [through x,y]`, its middle, and its radius or a place on it |
| `arc` | `x,y ~x,y x,y`, its start, a place on its way, and its end |
| `curve` | `x,y x,y x,y x,y`, a Bézier curve |
| `ellipse` | `x,y radius,radius [turned degrees] [part degrees degrees]`, all of it or the part between two angles |
| `polygon`, `path` | Nothing more. Their corners are under `outline` |

An open one can say `start` and `end`: `none|arrow|circle|square|arrow-open`, with `start-size x,y`, `start-width`, `start-style` and
`start-color`, and at the other end `end-size`, `end-width`, `end-style` and `end-color`.

**Outlines** are lists of corners. An arc in one is `x,y ~x,y x,y`. What is cut out of an area is under `holes`, each with an `outline`.

**Tables** are items with `table: texts`, `at`, the `columns` widths and `rows` heights in a line each, and `cells`, a list of the texts
of each row. `border` and `lines` say how the lines around and between are drawn, as a stroke with `no-outside`, `no-header`, `no-rows`
and `no-columns` for those that are missing. `look` and `font` are for all cells; `other cells` has those that differ, each with its
`cell` (row and column), and `covers`, `look`, `font` and `link` where needed.

**Paper** is `paper: A3 portrait`, or `size` and two lengths. Usually A4. The `title block` has `title`, `date`, `revision`, `company` and
`comments` from 1 to 9.

Items can end in `locked`, and in `id` where something names them.

## Sheets

A file in `schematic/` is one sheet. If it is shown at several places, there is still one file.

| Key | Says |
| --- | --- |
| `id` | The id of the sheet |
| `paper`, `title block` | See above |
| `bus names` | The nets of buses, in projects of older versions |
| `sheets` | The sheets below this one |
| `symbols` | The symbols |
| `wires`, `buses` | Runs of wires that lie end to end |
| `junctions`, `no connects` | Places, one in each row |
| `bus entries` | Where wires leave a bus |
| `labels`, `global labels`, `sheet labels`, `directives` | Labels by their kind |
| `rule areas` | Areas whose parts and nets are set apart |
| `drawings` | Shapes, texts, text boxes, pictures and tables |
| `groups` | `group`, its name; `block`, where it comes from; `members`, by id |
| `carries fonts`, `files` | As in the project |

### Symbols

```
- symbol: R12
  id: 5b0e6ab1-2a55-4a3d-8d5c-6d8e3f1f0c11
  from: Device:R
  symbol file: r_31f0
  at: 101.6,63.5 turned 90
  fields:
    Value: 10k
```

| Key | Says |
| --- | --- |
| `symbol`, `id` | Its reference and its id |
| `from`, `symbol file` | Its name in the library, and its file in `parts/symbols/` |
| `unit`, `body` | Which unit and which way of drawing it, where not the first |
| `at` | `x,y [turned whole number] [mirrored] [upside-down] [locked]` |
| `not fitted` | `true` if it is left out when the board is fitted |
| `leaves out` | Those of `simulation`, `parts list`, `board` and `placement` that it is left out of |
| `pin map`, `pin map kind`, `pins to pads` | Which map from pins to pads it uses where that is not the usual one, and what it changes in that |
| `passes nets on` | Whether chains of nets go through it, where that does not follow from what it is |
| `uses` | Pins that are used as something else, by their numbers |
| `other pins` | The same for pins whose number is there several times, or that have notes: `pin`, `after others` (how many come before it), `use` |
| `pins` | The numbers of its pins, for a symbol without a symbol file |
| `fields` | The texts of its fields |
| `auto texts` | `true` if its texts are placed by the program |
| `texts` | Where each field stands and how it looks, where that is not as in the symbol file |
| `variants` | By variant, what differs: `not fitted`, `not in simulation`, `not in parts list`, `not on board`, `not in placement`, `fields`, `other symbol` and the keys for pin maps |
| `lacks suffix` | `true` if its reference is not told apart from that of its copies |
| `places` | For a sheet that is shown more than once: by the path to the sheet, the `reference` there, or a map with that, `unit`, `lacks suffix` and `variants` |

Texts stand at places counted from their symbol, so a symbol that moves is one changed line: `x,y` and the look of a text, then
`[hidden] [with-name] [stays] [private]`. `with-name` shows the name of the field too, and one that `stays` is not placed by the program.

### The rest of a sheet

| What | How |
| --- | --- |
| A sheet | `sheet`, its name, with `id`, `file`, `page`, `at`: `x,y [size x,y] [width length] [color colour] [fill colour] [locked]`, `pins`, and like symbols `not fitted`, `leaves out`, `fields`, `auto texts`, `texts`, `variants`, `places` |
| A pin of a sheet | `pin`, its name, with `at`: `x,y left\|right\|top\|bottom [shape …]`, look of a text. Places count from the sheet. Usually `shape input` |
| Wires, buses | A stroke, `[locked] [id id]`, and two or more places |
| A junction | `x,y [size length] [color colour]` |
| A bus entry | `x,y x,y`, its place and how far it goes, a stroke, and `joins-buses` for one between two buses |
| A label | `label`, its text, with `at`: `x,y left\|right\|up\|down [shape …] [length length] [middle]`, look of a text. A directive has no text, and says its classes in `fields` |
| A shape | See above. With an outline: `line` and `outline` |
| A text | `text`, with `at`: `x,y`, look of a text, `[no-simulation]` |
| A text box | `text box`, with `box`: two corners, and `look`: look of a text, `[margin length] [margins length length length length]`, border, fill, `[no-simulation]` |
| A picture | `picture`, its name in `files/`, with `at`: `x,y [scale number] [turned degrees] [opacity number]` |
| A table | See above, with `at`: `x,y [upright]` |

A `shape` of labels and pins is `input|output|bidirectional|tri-state|passive|dot|round|diamond|rectangle`. The four `margins` are left,
top, right and bottom.

## Boards

Layers are `front`, `inner1` to `inner30` and `back`; `front-silk`, `front-mask`, `front-paste`, `front-glue`, `front-courtyard`,
`front-fab`, and the same for `back`; `edge`, `margin`, `drawings`, `comments`, `eco1`, `eco2`, `rescue`, and `user1` to `user45`; `none`
is no layer. Rules keep KiCad's names, such as `F.Cu`, since they are written in KiCad's language.

| Key | Says |
| --- | --- |
| `paper`, `title block`, `text variables` | See above |
| `variants` | The variants that the board knows, and what each is for |
| `layers`, `layer names`, `layer uses` | The layers there are, what the user calls them, and what copper is for where not signals: `power`, `ground`, `mixed`, `jumper`, `auxiliary`, `front` or `back` |
| `stack` | What the board is made of, see below |
| `finish`, `edge connector`, `plated edges`, `fixed insulation` | The finish of the copper, whether there is a connector at the edge (`plain` or `bevelled`), whether edges are plated, and whether the insulation is held to |
| `thickness` | How thick the board is |
| `mask` | `[expansion length] [thinnest length] [bridges]` |
| `paste` | `[margin length] [share number]` |
| `vias` | How vias are finished where they do not say so: `masked`, `covered`, `plugged`, `[filled] [capped]`. Usually only masked |
| `drill origin`, `grid origin` | Where drill files and the grid count from |
| `lines start` | By layer, where the lines of areas filled with lines start |
| `drill marks` | The marks of the drill map, see below |
| `old teardrops` | `true` for a board from before teardrops had settings, which keeps them as areas |
| `carries fonts`, `files` | As in the project |
| `kicad plotting` | How KiCad plots the board. It goes back into the files for KiCad |
| Settings | `least`, `track widths` and more, see below |
| `frozen` | For a locked board: `text variables`, `net classes`, `nets in classes` and the rest of what boards share, as it was |
| `own nets` | Nets that a person has kept as the board's own, which its schematic does not have, in one line |
| `removed here` | Parts of the schematic that a person has taken off this board: `symbol`, and `part` for people to read |
| `never matched` | `true` for a board that has never matched its schematic, such as one from KiCad that is not as its schematic says |
| `sheets` | The sheets that parts are on: `sheet`, `path`, and `file` where that is no sheet of the project |
| `parts`, `tracks`, `areas`, `drawings` | See below |
| `grids` | Grids for a part of the board, see below |
| `groups` | `group`, its name; `block`, where it comes from; `members` |
| `generated` | What is made from values, such as length tuning: `generated`, its kind, with `name`, `layer`, `members`, `templates` (each a `template` with `net` and a `via`), and its values in `numbers`, `flags`, `texts`, `places`, `paths` and `cells` |
| `constraints` | `constraint`: its kind and `[value number] [only-measured]`, with `members`, each `item [at whole\|start\|end\|mid\|center\|radius\|vertex] [corner whole number]` |
| `chains` | By name, the `nets` of a chain and the pads that it goes `from` and `to` |
| `accepted` | Faults that are accepted: `fault`, `at`: `place [on layer]`, `items`, `note`, and `about`, the references of the parts for people to read |

Constraints are `coincident`, `horizontal`, `vertical`, `parallel`, `perpendicular`, `collinear`, `symmetric`, `equal-length`,
`equal-radius`, `point-on-line`, `midpoint`, `fixed-position`, `fixed-length`, `concentric`, `fixed-radius`, `angular-dimension`,
`tangent`, `arc-angle`, `horizontal-distance` and `vertical-distance`. The last two are how far two places are apart along one axis. A member
`00000000-0000-0000-0000-000000000001 at center` is no item but the point that the board counts from.

### Parts

| Key | Says |
| --- | --- |
| `part` | Its reference |
| `symbol`, `id` | Which one it is, see above |
| `sheet`, `sheet file` | Only where they are not as under `sheets` |
| `suits`, `units` | The footprints that suit its symbol, and the pins of each unit |
| `footprint` | Its file in `parts/footprints/` |
| `at` | `x,y [turned degrees] [back] [scaled number number] [locked] [placed]` |
| `not fitted` | `true` if it is left out when the board is fitted |
| `leaves out` | Those of `schematic`, `placement`, `parts list` and `simulation` that it is left out of |
| `classes` | Its component classes |
| `own rules` | `[clearance length] [mask-margin length] [paste-margin length] [paste-share number] [joins none\|spokes\|solid\|spokes-for-holes]` |
| `fields` | The texts of its fields |
| `texts` | Where a field stands and how it looks, seen from the front, where that is not as in the footprint file: `x,y`, look of a text, `[on layer] [cut-out] [hidden]`. Usually upright and on `front-silk` |
| `variants` | By variant, what differs: `not fitted`, `not in parts list`, `not in simulation`, `not in placement`, `fields` |
| `pads` | By number, the net of the pad. A map of `net`, `pin` and `type` for one whose pin has a name or is not `passive`, and a list where pads of one number differ |
| `copper` | The nets of copper in the footprint that is no pad, in the order of its file |
| `was` | What the schematic said of the part when the two last matched, where a person has changed it on the board since: `part`, `footprint` (its name in the libraries), `fields`, `not fitted`, `leaves out` and `pads`, and only what differs |

A part says nothing else. A part with other pads, models or courtyards than others has a footprint file of its own.

### Footprint and symbol files

They are KiCad's own `.kicad_mod` and `.kicad_sym`, without ids and in a fixed order, so the same content gives the same bytes. They are
called after the footprint and four or more digits from what is in them when they are first made, and keep that name from then on. Files
with the same in them become one. When a footprint changes for all its parts, its file changes; when it changes for some, these get a file
of their own. A file that a locked board uses is never changed.

The fields of a footprint stand where most of its parts have them, so that few parts need to say it.

### Tracks and vias

They are under their nets:

```
tracks:
  GND:
    - front 0.25 10,10 20,10 ~22,11 23,13 23,40
    - via 23,40 0.6 hole 0.3
```

A **track** is `layer width [bare] [mask-margin length] [locked] [id id] x,y [~]x,y …`. A place after a `~` is the middle of the arc to
the next. Pieces that lie end to end and look alike are one run. `bare` has no mask over it.

A **via** is `via x,y size` and these words:

| Word | Says |
| --- | --- |
| `hole length` | How wide its hole is |
| `through`, `blind`, `buried`, `micro` | What it is, and the two layers it goes between. Usually through all layers |
| `unused-rings` | What becomes of rings on layers without a track: `keep`, `remove`, `keep-ends` or `only-ends`. Usually `keep` |
| `masked`, `covered`, `plugged` | `yes` or `no`, or for front and back `yes/no`, `yes/-`, `no/yes`, `no/-`, `-/yes`, `-/no`, where `-` leaves it to the board |
| `filled`, `capped` | `yes` or `no`. The board says it where the via does not |
| `back-drill`, `front-drill` | A second and third hole: how wide, and the layers it goes from and to |
| `front-mouth`, `back-mouth` | `cone` or `step`, then how wide, how deep, and the angle, 0 where that is not known |
| `free` | It keeps its net whatever it touches |
| `teardrops` | Tracks widen towards it, with `teardrop-length` 0.5, `teardrop-longest` 1, `teardrop-width` 1, `teardrop-widest` 2, `teardrop-filter` 0.9, `teardrop-curved`, `teardrop-one-track` and `teardrop-in-areas`; the values are the usual ones |

A via that is not as wide on all layers has `sizes` beside its `line`: by layer, or for all in the middle as `inner`.

### Areas

| Key | Says |
| --- | --- |
| `area` | `filled`, or `rules` for one that forbids or sets apart |
| `net`, `name`, `id`, `locked`, `layers`, `priority` | What they say. Areas of higher priority are filled first |
| `teardrop` | `pad` or `track`, for teardrops of older boards |
| `fill` | `[as solid\|hatch\|thieving] [clearance length] [thinnest length] [joins none\|spokes\|solid\|spokes-for-holes] [gap length] [spokes length] [corners sharp\|chamfered\|round] [corner-size length] [islands remove\|keep\|remove-small] [smallest-island number]`. Usually solid, 0.5 clear, no thinner than 0.25, with spokes of 0.5 over gaps of 0.5, without islands; the smallest island is in mm², usually 10 |
| `net of lines` | For `as hatch`: `[width length] [gap length] [turned degrees] [smoothing whole number] [smoothing-size number] [smallest-hole number] [thin-border]`. Usually 1 wide, 1.5 apart, 0.1 and 0.15 |
| `evened out` | For `as thieving`, copper on no net: `[pattern dots\|squares\|hatch] [size length] [gap length] [width length] [staggered] [turned degrees]`. Usually dots of 0.5, 1 apart, lines 0.3 wide |
| `drawn` | How its edge is shown: `[edge plain\|fully-hatched\|hatched] [pitch length]`. Usually hatched, 0.5 apart |
| `lines start` | By layer, where its lines start |
| `keeps out` | Those of `tracks`, `vias`, `pads`, `fills` and `parts` that an area of rules forbids |
| `places parts` | `true` if parts are placed in it, those of `parts of sheet`, `parts of class` or `parts of group` |
| `repeats` | The layout in it is that of others with the same link: `link [not-places] [not-tracks] [only-connected-tracks] [not-others] [not-locked] [grouped] [from id]` |
| `outline`, `holes` | Its corners |

Copper that is worked out is not in there, see [the cache](#filled-copper).

### Drawings

They are under their layers.

| What | How |
| --- | --- |
| A shape | See above, with `[bare] [mask-margin length]`. One of copper has its `net` beside its `line` |
| A text | `text`, with `at`: `x,y`, look of a text, `[cut-out]` |
| A text box | `text box`, with `box`: two corners, or an `outline` where it is turned, and `look`: look of a text, margins, `[no-border]`, border, `[cut-out]` |
| A picture | `picture`, its name in `files/`, with `at`: `x,y [scale number] [turned degrees] [opacity number]` |
| A barcode | `barcode`, its text, with `at`: `x,y width,height [kind code-39\|code-128\|data-matrix\|qr\|micro-qr] [turned degrees] [text-size length] [spare low\|medium\|quarter\|high] [no-text] [cut-out] [margin x,y]`. Usually `qr`, `low`, with texts of 1.5 |
| A dimension | `aligned`, `orthogonal`, `radial`, `leader` or `center` and two places, then the words below. Beside its `line`: its `text` and `at`, `before` and `after`, and `instead`, a text in place of the value |
| A target | `target x,y [size length] [width length] [slanted]`. Usually 5 wide |
| A point to measure from | `point x,y [size length]`. Usually 1 wide |
| A drill map | `drill-map x,y [size length] [between layer layer] [back-drill] [unplated] [no-slots] [cross]`. Usually with marks of 1.5 |
| A drill chart | `table: holes`, with `at`: `x,y [turned degrees] [unit millimetre\|inch\|mil] [digits whole number]`, and `holes`: `[no-plated] [no-unplated] [no-vias] [no-slots] [no-back-drills] [no-castellated] [no-totals] [marks-in whole number]`, `marks` and `rows about` by row |
| A table of the stack | `table: stack`, else the same |

The words of a dimension, with what is usual: `height` 0, `vertical`, `leader` 3.81, `frame none|rectangle|circle|rounded-rectangle`,
`width` 0.2, `arrows` 1.27, `arrows-in`, `extension` 0.58642, `offset` 0, `text outside|in-line|free`, `text-turned-freely`,
`unit inch|mil|millimetre|automatic` (automatic), `unit-shown none|bare|in-brackets` (bare),
`digits 0|1|2|3|4|5|2-by-unit|3-by-unit|4-by-unit|5-by-unit` (4), `no-end-zeros`.

Tables that are made from the board have the columns that they show under `shows`: `column`, `heading`, `align`, `width`, `hidden`. The
rest is as in other tables, without `cells`: these are worked out.

**Grids** are `square x,y width,height spacing,spacing` or `polar x,y radius degrees spacing degrees`, then
`[turned degrees] [priority whole number] [ticks whole number] [not-cursor] [not-tracks] [not-parts]` for what does not snap to them.

### What the board is made of

`stack` has an item for each layer from the front: `layer`, which is `insulation` between copper, `type`, `sheet`: `[thickness length]
[fixed] [er number] [loss number] [frequency number] [model constant|djordjevic-sarkar]`, `material`, `color`, and `more sheets` for
insulation of several sheets. What is usual follows from the layer: copper is 0.035 thick, the mask 0.01 with an `er` of 3.3, insulation
is FR4 with an `er` of 4.5 and a `loss` of 0.02.

`drill marks` has `name`; `alike in`, what holes with the same mark have in common; `look`: `[with
shapes|letters|shapes-then-letters|size-text] [size length] [width length] [not-lasting] [plated length length] [unplated length
length]`; `tolerances`, each `plated` or `unplated` and the `diameter`, how much `wider` and how much `narrower`; and `marks` with `mark`, one of `shape`, `letter` or `size
as text`, and `description`.

### Settings of a board

| Key | Says |
| --- | --- |
| `least` | The least that is allowed, whatever rules say, see below |
| `track widths` | Widths to choose from, in one line |
| `via sizes` | Sizes to choose from: `size [hole length]` |
| `pair sizes` | The same for pairs: `width [gap length] [via-gap length]` |
| `teardrops` | How new ones are, at `round`, `corners` and `track ends`: `[on …] [length number] [longest length] [width number] [widest length] [curves whole number] [up-to number] [over-two-tracks …] [on-pads-in-areas …]` |
| `net classes` | `[clearance length] [track length] [via length] [hole length] [microvia length] [microvia-hole length] [buried-via length] [buried-via-hole length] [pair length] [pair-gap length] [pair-via-gap length] [narrow-at-pads true\|false]` and how equally long its nets are, see below; with a tuning profile, a map of `line` and `tuning` |
| `tuning` | What nets are tuned to: `profile`, `line`: `[of single\|pair] [impedance number] [frequency number] [in-time …] [makes-rules …] [with-mask …] [via-delay whole number] [bridge-delay whole number]`, `layers`: `layer [width length] [gap length] [delay whole number] [above layer] [below layer]`, and `vias`: `from to [via-from layer] [via-to layer] [delay whole number]` |
| `rules` | The design rules, see below |
| `checks` | `ignore`, `warning` or `error` for each check that is not as usual |
| `kicad settings` | As in the project |

Words before `…` have `true` or `false` after them.

How equally long the nets are that go by a class: `[equal …] [equal-within length] [equal-within-delay whole number] [equal-in-pairs …]
[equal-within-pairs length] [equal-within-pairs-delay whole number] [equal-delays …] [equal-through-parts …]`. `equal` is for all of them,
measured against the longest, and `equal-in-pairs` for the two nets of each pair. They may differ by 0.5 and 0.1 where nothing else is said,
or with `equal-delays` by 3000000 and 600000 attoseconds. A net counts with those that it goes on in behind a resistor, unless
`equal-through-parts` is `false`.

| Key in `least` | For | Usually |
| --- | --- | --- |
| `clearance`, `connection`, `track` | The gap between copper, the narrowest joint, the width of tracks | 0, 0, 0.2 |
| `ring`, `via`, `hole` | The ring of vias, their size, any hole | 0.1, 0.5, 0.3 |
| `microvia`, `microvia hole` | The same for microvias | 0.2, 0.1 |
| `edge clearance`, `hole clearance`, `hole to hole` | From copper to the edge and to holes, and between holes | 0.5, 0.25, 0.25 |
| `silk clearance`, `silk text height`, `silk line` | Print on the board | 0, 0.8, 0.08 |
| `groove` | The narrowest groove that counts for creepage | 0 |
| `spokes` | How many spokes a pad must have | 2 |
| `mask to copper` | From the opening of the mask to copper | 0 |
| `roundness` | How far a polygon can be from the round shape it stands for | 0.005 |
| `vias count in lengths` | Whether the height of vias counts | true |

**Rules** are in their order, of which the last that fits counts:

```
rules:
  - rule: mains
    when: A.hasNetclass('Mains') && B.hasNetclass('Low')
    severity: error
    clearance: '6 .. 8'
    creepage: '8'
```

`rule` is the name. `when` is a condition in KiCad's language, `'on'` (in quotes, as YAML takes the word for a flag) a layer, `outer` or
`inner`, `severity` is `ignore`, `warning`, `error` or `exclusion`, and `note` is for people. Limits are written
`least .. wanted .. most`, two of them as `least .. most`, and `any` is no limit. One alone is the least; for `skew`, `pair apart`,
`vias`, `stub length`, `microvia stack` and `hole depth` it is the most. Lengths are in millimetres where no other unit stands there. With
`within pairs` after its name, a limit holds inside pairs only.

Limits are `clearance`, `creepage`, `hole clearance`, `hole to hole`, `edge clearance`, `hole`, `courtyard clearance`, `silk clearance`,
`text height`, `line width`, `track width`, `track piece`, `track angle`, `connection`, `ring`, `spoke gap`, `spoke width`, `spokes`,
`mask margin`, `mask sliver`, `paste margin`, `paste share`, `via`, `length`, `chain length`, `stub length`, `return path`, `skew`,
`pair gap`, `pair apart`, `vias`, `microvia stack`, `hole depth`, `physical clearance` and `physical hole clearance`. Others have words:
`joins` is `solid`, `spokes` or `none`; `must be` is a condition; `loose vias` and `bridged mask` stand alone; and `forbid` is a list of
`tracks`, `vias`, `through vias`, `blind vias`, `buried vias`, `microvias`, `pads`, `fills`, `texts`, `drawings`, `holes` and `parts`.

A rule file of KiCad that says something in a way there are no words for is kept as it is, under `kicad rules`.

## Whole saves

A project in one file is whole if it opens: its list of files is at its end, and each file in it has a check sum.

A directory is saved file by file. `.cache/save` tells other programs when that is done. It is one line, a word and an id that is new with
every save:

| Line | Says |
| --- | --- |
| `saving <id>` | A save is under way, or was broken off. It is written before any other file of the project is changed or removed |
| `saved <id>` | The save with this id is complete. It is written after all others, even if nothing else changed |

To read a project as one save left it:

1. Read `.cache/save`. If it is there and doesn't start with `saved `, the project isn't whole: try again later.
2. Read all files of the project.
3. Read `.cache/save` again. If it isn't the same as before, byte by byte, or is there only now, start over.

`openSavedProject` of `dittotrace-project` does this, and also refuses a project that lacks one of its sheets or boards. Without the file,
as in a fresh clone or after saves by an older dittoTRACE, the project is taken as it is. Git leaves the file out like the rest of the
cache, so it never shows up as a change or a conflict. That also means that it says nothing of what Git or another program changes: files
can be half way through a checkout while it says `saved`. To hear of saves, it is enough to watch this one file. To hear of changes by Git
too, watch `watchedFiles` of the project, and read again after the last change. If a save was broken off, the line stays at `saving` until
dittoTRACE saves the project again.

## Filled copper

The fills of areas, teardrops and the outlines of texts in fonts are worked out from the rest, and are in `.cache/<board>.copper`. The
file has a check sum of all that they follow from: the board, its footprint files, what the project says that has an effect on boards, and
the version of the code that fills. If that does not fit, the board opens without copper, and has to be filled before files for
manufacture are made. So the cache can be deleted at any time, and never has to be merged.

## Locked boards

A locked board stays as it is, whatever changes around it. Its copper is in `boards/<name>.fill`, which goes into Git. Its footprint files
are not changed any more. The text variables, net classes and other settings that boards share are copied into its file under `frozen`.

## Merges with Git

These cases are tested with Git itself (`GitMergeTest`):

| Two branches | Come to |
| --- | --- |
| Move different parts, lay tracks on different nets, change values | Both changes |
| Move the same part | A conflict on its line |
| Add parts that stand next to each other in the file | A conflict where keeping both sides is right |
| Lay tracks that cross | Both tracks, and the design check finds them |
| Change a footprint for different parts | A footprint file for each |
| Change the same footprint file | A conflict in it |
| Rename a net, and lay a track on it | The track follows the new name if the net keeps its place in the order of names. If not, a conflict; with both sides kept, the track follows the pads that it touches at the next update of the board, and one that touches none is asked about |
| Change a value in the schematic, and the same one on the board | Both changes, and the next update of the board asks which it is to be |
| Update the board from the same change of the schematic | One change |

A net that is under `tracks` twice after a merge is joined, with a warning. A file with the marks of a conflict is not opened.

## KiCad

A project of KiCad opens as one with a single board. Its files stay as they are, and the project is saved in a directory of its own. What
could not come along, files that nothing names, and paths out of the project are listed.

Projects are written for KiCad 11 and 10. KiCad has one board for each schematic, so each board but the first becomes a project in a
folder of its own, with a copy of the schematic. All that the files for KiCad do not say is listed with its place: that boards are locked,
for a variant or leave parts out, and for version 10 what only 11 has, such as notes on items.
