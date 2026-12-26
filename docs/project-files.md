# Project files

A project is one schematic and the boards that are laid out for it. It is saved in one of two ways, which hold the same files byte
by byte, so either can be made from the other without loss:

- as a **directory**, which suits Git: KiCad's own text files, and `project.dittotrace`, which says what those do not;
- as one **file**, `<name>.dittotrace`: a ZIP file of exactly what the directory holds. The same project always comes to the same bytes.

The first bytes tell them apart: a ZIP file starts with `PK`, the project's own file in a directory with `{`.

```
amp/
  project.dittotrace     the list of boards, see below
  amp.kicad_pro          settings of the schematic and of the first board, and all that the boards share
  amp.kicad_sch          the first sheet; others are beside it or in folders
  amp.kicad_pcb          the first board
  amp.kicad_dru          its design rules, where some are written
  pocket.kicad_pcb       the second board
  pocket.kicad_pro       its settings
  pocket.kicad_dru
  sym-lib-table, fp-lib-table, libraries, models, drawing sheets, data sheets
```

KiCad opens `amp.kicad_pro` as the project it knows, with the first board, and each other board by itself under its own rules. A
directory without `project.dittotrace` is a project of KiCad, and opens as one with a single board.

## project.dittotrace

JSON, with the members in the order of their names, so that Git merges it well. Paths start at the directory and have `/` between
their steps; none leads out of it.

| Member | Says |
| --- | --- |
| `format`, `version` | `"dittoTRACE project"` and `1`. A file of a higher version is not opened |
| `name` | What the project is called |
| `settings` | The `.kicad_pro` file with what is shared |
| `schematic` | The file of the first sheet. Missing where there is no schematic |
| `boards` | The boards in the order in which they are shown |
| `attached` | Files that belong to the project though no other file of it names them |

| Member of a board | Says |
| --- | --- |
| `file` | The `.kicad_pcb` file, which tells the board from the others. Its rules are in the files of the same name |
| `name` | What the board is called |
| `variant` | The variant of the design that the board is laid out for. Without it, all variants without a board of their own are built on it |
| `left_out` | The parts that are not on the board on purpose, by the paths to their symbols |
| `locked` | `true` for a board that stays as it is, such as one that has been made |

Members that are not known are kept.

## What boards share

The settings of each board are in a `.kicad_pro` file of its own, complete, as KiCad reads it. Shared by all boards, and written into the
file of each, are the text variables, the component classes, the colours of nets, and which nets are in which class. Each board's own
are the sizes of the net classes, the rules, the severities, the accepted faults and the rest.

## Which files are part of a project

Those that `project.dittotrace` names, the library tables, and all in the directory that one of these names in turn, as sheets,
libraries, 3D models, data sheets or models for simulation. Opening a project also tells which other files are there, which stay
behind when it is saved elsewhere, and which it uses from outside its directory. What KiCad keeps for one user, as `.kicad_prl` files and backups, counts as neither.
