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

The kernel does not go online and keeps no keys. The host asks the supplier and hands over what it got.

| For | Use |
| --- | --- |
| Reading a table of parts | `readCatalogue`, or build a `PartCatalogue` from the answers of an API |
| Asking LCSC | `Lcsc.search` makes the signed call for the host to send, and `Lcsc.read` reads the answer |
| Asking EasyEDA | `EasyEdaAsker` says whether a call is needed at all, and `EasyEdaPart` is what came of it |
| Searching | `PartCatalogue.search("4k7 0603 1%", PartWish(count = 500))`: values are compared by what they mean |
| A symbol and a footprint for a part | `DrawingFinder.find`: `NAMED` in a library, `LIKELY` by its name, or the `USUAL` one as for resistors. Null where no library has one |
| Giving a part to symbols | `EditSymbols(spots, part.fieldsFor(house))`, which can be undone |
| Checking a design before it is ordered | `DesignParts`: no number, not found, too few in stock, another case or value, what it all costs, and `othersFor` for parts to use instead |
| What keeps a house from fitting the parts | `ExportSource.assemblyProblems(house)` |
| All files for an order | `ExportChoice.forAssembly(board, house, corrections)`, which goes by the preset for the house |
| Export settings under a name | `ExportPreset.SHIPPED` and `ExportPresets`, see below |

The numbers are in the fields `LCSC` and `MPN`. Other names that libraries give them are read as well.

`PartCatalogue` holds all of its parts in memory. It is for the answers to a search and for lists of some ten thousand parts, not for the
millions that LCSC has.

## Export presets

`ExportSettings` has all that can be set for an export and is the same for every board. `ExportPresets` holds those of a person beside the
shipped ones for dittoTRACE, JLCPCB and PCBWay; the host keeps its text. The one for JLCPCB is called "LCSC parts", as JLCPCB's terms keep its name
out of programs. What the two makers ask for, looked up on 28 December 2026:

| | JLCPCB | PCBWay |
| --- | --- | --- |
| Source | "How to Generate Gerber and Drill Files From KiCad 9", November 2026 | The pictures in the help pages for KiCad 8 (June 2024) and 9 (September 2025), and its plug-in for KiCad |
| File endings | Protel | `.gbr` in both pages and the plug-in. Only a page of 2021 asks for Protel |
| X2 commands | On | Off in both pages; an older page says that files with them are not accepted. The attributes are then comments, which any reader passes over |
| Drill files | Excellon, mm, with a decimal point | The same. The plug-in alone writes inches |
| Start point | The corner of the sheet | The drill and place origin for Gerber and placement files. The pages leave drill files at the corner, which would not fit the rest, and the plug-in does not |
| Plated and bare holes | Two files | Two in the page for KiCad 8 and the plug-in, one in the page for KiCad 9. Here two |
| Slots | Drilled (`G85`) | Milled |
| Print over mask openings | Not said | Cut off in the page for KiCad 8 and the plug-in |

## Drawings from EasyEDA

`dittotrace-easyeda` turns what EasyEDA has for a number of LCSC into a symbol, a footprint and the place of a 3D model. For each part:

1. `EasyEdaAsker.next(number, kept, now)` gets what the host has kept for the part, if anything, and says to use it, to make a call, or to wait.
2. The host makes the call and hands the status and the text to `take`. Where the answer `isKept`, it stores the text and the time.
3. `EasyEdaPart` has the symbol and the footprint, and says in words what could not be read and which pins have no pad.
4. The model is a file of its own: `ask(model.step, now)`, then `answered`, and `footprintWithModel` puts it where it belongs. Its files never change, so one that is stored is good for ever.

EasyEDA lets no other website ask for parts, so this works in a desktop app and not in a page in a browser. The models can be had from both.

EasyEDA is not to be bothered more than need be:

- it is asked for a part only when somebody picks it, never for a list or ahead of time;
- there is one call at a time and a second between two;
- an answer is good for 30 days, and that there is nothing for a part is good for one day. Asking anew by hand works from a minute on;
- after a refusal nothing is asked for a minute, then two, four and so on up to an hour, or for as long as EasyEDA says. An older answer is used meanwhile;
- a part that is in a design has its drawings there and needs no call.

EasyEDA rounds to four places of a hundredth of an inch, so that sizes come out some nanometres off. Those of pads and lines are rounded to a ten
thousandth of a millimetre, which gives back what was drawn. The body of the part gives the courtyard, which EasyEDA does not have. Pins hardly ever
say what kind they are; such a pin becomes a passive one. EasyEDA's drawings are made by many hands: look at a footprint before ordering, as with any.

## How parts are turned

A placement file says how far a part is turned from how it lies in its tape. JLCPCB and the footprints of KiCad often do not agree on that, and
nobody publishes a list. `PlacementCorrection` holds what a user found out, for a kind of footprint or for one part number, and
`PlacementCorrection.read` takes the lists of two plug-ins of KiCad. Whatever is not in such a list has to be looked at in JLCPCB's preview.

For parts on the back JLCPCB is given the turn as seen from behind and the place as seen from the front. Its guides do not say so; both plug-ins do it.
A third, JLCKicadTools, notes that JLCPCB has counted this way since about July 2022 and otherwise before, so older files are no measure.
The place is the middle of the pads that are soldered. Bare holes do not count, as those that the footprint of a socket has for its switch.
