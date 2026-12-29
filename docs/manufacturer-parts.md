# Parts of manufacturers

How a design gets parts that a manufacturer can fit, and what each manufacturer lets a program do. Looked up on 27 December 2026.

## What there is to use

| Source | Has | Way in | Terms that matter here |
| --- | --- | --- | --- |
| JLCPCB | A parts library with stock, prices and whether a part is basic, preferred or extended | A components API at api.jlcpcb.com, free. One applies with an account; earlier orders and the company are looked at, and not all are accepted | No use of its name or logo in a program, its web address or advertisements without consent. The key, and data got with it, may not be passed to others without written consent. Pages of the website may not be copied or passed on |
| LCSC | The same parts, sold singly | An API at lcsc.com/agent, free after a review. It answers only calls from network addresses that the customer has registered. 1,000 searches a day and 200 a minute for each customer | Keys stay within one's company. No capture in bulk, no passing on of data, data sheets or pictures, no merging into another API. LCSC has to be named as the source |
| EasyEDA | Symbols, footprints and 3D models for these parts | No official way was found. Its own editor, and programs that convert its drawings, use addresses that are not documented and may change | Its software is licensed for internal business or personal purposes. What is on the site may not be copied into other works |
| PCBWay | No parts library with stock. It buys what the parts list names | An API for partners, by e-mail, for bare boards. The one for assembly is "still under construction" | - |

So dittoTRACE cannot ship a catalogue, a shared key or drawings of EasyEDA. What it can do:

- each user puts in a key of their own, or opens a table of parts they have, and the program asks the supplier from their machine. For LCSC they have to
  register its address too, which is no use where that changes;
- symbols, footprints and 3D models come from the libraries at hand, and the program says how sure it is that they fit;
- where no library has them, the program gets those of the one part that somebody picks from EasyEDA, straight to that person's computer;
- parts lists and placement files come out as each manufacturer reads them.

## In the kernel

The kernel does not go online, keeps no keys and knows no supplier's addresses. The module `dittotrace-suppliers` in the repository dittoTRACE
asks LCSC and EasyEDA. What it gets becomes what the kernel knows: parts, symbols and footprints.

| For | Use |
| --- | --- |
| Reading a table of parts | `readCatalogue`, or build a `PartCatalogue` from the answers of an API |
| Searching | `PartCatalogue.search("4k7 0603 1%", PartWish(count = 500))`: values are compared by what they mean |
| A symbol and a footprint for a part | `DrawingFinder.find`: `NAMED` in a library, `LIKELY` by its name, or the `USUAL` one as for resistors. Null where no library has one |
| Giving a part to symbols | `EditSymbols(spots, part.fieldsFor(house))`, which can be undone |
| Checking a design before it is ordered | `DesignParts`: no number, not found, too few in stock, another case or value, what it all costs, and `othersFor` for parts to use instead |
| What keeps a house from fitting the parts | `ExportSource.assemblyProblems(house)` |
| All files for an order | `ExportChoice.forAssembly(board, house, corrections)`, which goes by the preset for the house |
| Export settings under a name | `ExportPresets`, see below |
| Stacks of layers under a name | `StackPresets` and `ChangeStack` in `dittotrace-board-editing`, see below |

The numbers are in the fields `LCSC` and `MPN`. Other names that libraries give them are read as well.

`PartCatalogue` holds all of its parts in memory. It is for the answers to a search and for lists of some ten thousand parts, not for the
millions that LCSC has.

## Export presets

`ExportSettings` has all that can be set for an export and is the same for every board. `ExportPresets` ships those for dittoTRACE, JLCPCB and
PCBWay and reads a person's own, whose text the host keeps. The one for JLCPCB is called "LCSC parts", as JLCPCB's terms keep its name
out of programs. What the two makers ask for, looked up on 28 December 2026:

| | JLCPCB | PCBWay |
| --- | --- | --- |
| Source | "How to Generate Gerber and Drill Files From KiCad 9", November 2026 | The pictures in the help pages for KiCad 8 (June 2024) and 9 (September 2025), and its plug-in for KiCad |
| File endings | Protel | `.gbr` in both pages and the plug-in. Only a page of 2021 asks for Protel |
| X2 commands | On | Off in both pages; an older page says that files with them are not accepted. The attributes are then comments, which any reader passes over |
| Drill files | Excellon, mm, with a decimal point | The same. The plug-in alone writes inches |
| Start point | The corner of the sheet | The page for KiCad 8 has the corner of the sheet for all files. The page for KiCad 9 has the drill and place origin for Gerber and placement files and leaves drill files at the corner, which do not fit together. The plug-in has the origin for all, and so has the preset |
| Plated and bare holes | Two files | Two in the page for KiCad 8 and the plug-in, one in the page for KiCad 9. Its list of file endings has both files of KiCad. Here two: in one file only comments say which holes stay bare, and a reader that passes over them would plate all |
| Slots | Drilled (`G85`) | Milled |
| Print over mask openings | Cut off in the page for KiCad 8, not said in the one for KiCad 9 | Cut off in the page for KiCad 8 and the plug-in |

## How parts are turned

A placement file says how far a part is turned from how it lies in its tape. JLCPCB and the footprints of KiCad often do not agree on that, and
nobody publishes a list. `PlacementCorrection` holds what a user found out, for a kind of footprint or for one part number, and
`PlacementCorrection.read` takes the lists of two plug-ins of KiCad. Whatever is not in such a list has to be looked at in JLCPCB's preview.

For parts on the back JLCPCB is given the turn as seen from behind and the place as seen from the front. Its guides do not say so; both plug-ins do it.
A third, JLCKicadTools, notes that JLCPCB has counted this way since about July 2022 and otherwise before, so older files are no measure.
The place is the middle of the pads that are soldered. Bare holes do not count, as those that the footprint of a socket has for its switch.
