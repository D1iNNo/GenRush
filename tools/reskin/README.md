# reskin

Seasonal versions of a spawn schematic made by swapping blocks, no rebuilding.

```
node christmas.js CherryFarm.schem CherryFarmXmas.schem
```

`christmas.js`: cherry trees → snowy spruce with red / gold baubles, pink / purple / magenta → red, pastel blue → white,
plants removed, a snow layer on grass, hills, trees and roofs (paths, plaza and the wheat farm stay clear), and the
"EASTER!" sign over the farm becomes "MERRY XMAS" on red / green flags (`SIGN`, `FONT`, `TEXT` in the file). The swap
list is at the top of the file.
`cut.js` cuts a box out of a schematic to repaste only that part. The farm field is
`node cut.js CherryFarmXmas.schem FarmField.schem 193 11 126 269 12 240`, pasted with
`/gensadmin paste FarmField 1058 110 943 world air` and then `/gensadmin zone scan farm reset` (the farm zone uses
`marker: WHEAT`, so every wheat block becomes a spot).
`nbt.js` reads and writes Sponge v3 `.schem` files with every tag kept.

The spawn (Cherry Farm, bought map) sits with its min corner at `865 99 817` in `world`. Put the file in
`plugins/GenRush/builds` and paste over the old one:

```
/gensadmin paste CherryFarmXmas 865 99 817 world air
/gensadmin paste CherryFarm 865 99 817 world air      (back to normal)
```
