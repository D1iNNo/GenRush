# island-builder

Makes `island.schem`, the starter island every player gets with `/island`: a round floating grass island
(about 23 blocks across) with a stone underside, an oak tree on the north side, some flowers and grass, and an
open middle for gens.

```
node build.js            # writes island.schem here
```

Copy it to `plugins/GenRush/builds/island.schem` on the server. The grass top is schematic y 15 and the centre is
x 12, z 12, which matches `config.yml` `islands.paste-offset: [-12, -15, -12]`. New islands use the new file after
`/gensadmin reload`; existing islands don't change. Uses `../reskin/nbt.js` to write the file.
