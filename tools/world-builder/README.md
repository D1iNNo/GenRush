# world-builder

Generates the GenRush world as one Sponge schematic: a floating spawn island (plaza, fountain, trees), a bridge east
to a mountain with one big open cave (the mine, about 210 x 210 inside, flat ore floor, lit by ceiling clusters and invisible
light blocks) and a bridge west to a farm island with 289 fields (17 x 17, 9 x 9 farmland each, no water).

```
node generate.js
```

Writes to `out/`:

- `genrush_world.schem`: 640 x 128 x 256. Paste with `/gensadmin paste genrush_world -320 48 -128 world`.
- `genrush_world.png`: top view, and `genrush_cave_slice.png`: everything at head height (shows the cave inside).

Marker blocks become the zones' spots with `/gensadmin zone scan <zone>`:

- `sponge`: mine spots, the cave floor (3 deep) and its inner walls up to 12 blocks above the floor.
- `wet_sponge`: farm spots, one above every farmland.

After changing the build, re-paste over the old one with `air` at the end of the paste command and scan with `reset`:
`/gensadmin paste genrush_world -320 48 -128 world air`, `/gensadmin zone scan mine reset`, `/gensadmin zone scan farm reset`.

The coordinates here (cave centre, field grid, entrances) must match `zones.yml` (min / max / spawn) and
`config.yml` spawn. Walking level is y 100, spawn is at 0 101 12, the mine entrance at 84 101 0, the farm entrance
at -74 101 0. `lib.js` (grid, noise, schematic writer) is copied from SlotCore's `tools/mine-builder`.
