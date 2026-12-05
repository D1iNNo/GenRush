# GenRush

A standalone Gens server plugin (Paper 26.2, built against the 1.21.4 API, Java 21). Players place generator blocks,
the gens drop items while their owner is online, and the drops sell for money. On top of that there's a big
packet-based **mine** and **farm** next to spawn, an enchantable **tool** (pickaxe / hoe) with a backpack, and
**prestige** that unlock better ores and crops.

## Build & install

`mvn package` → `target/GenRush-0.1.0.jar`. Needs **Vault** with an economy plugin (EssentialsX) and **PacketEvents**
(2.14+ for 26.2). The world (spawn, mine cave, farm) comes from `tools/world-builder` (see its README).

## How it plays

**Gens**
- `/gens` menu: buy a tier 1 gen, buy more gen slots, Upgrade All, sell.
- Place a gen item to place a generator. Gens can't be mined. The owner (or `genrush.admin`) left-clicks to take
  one gen off the stack, or sneak + left-clicks to take the whole stack back as items at its tier.
- **Sneak + right-click** a gen to upgrade it one tier. **Upgrade All** upgrades every gen, lowest tier first,
  until the money runs out.
- Every `drop-interval-ticks` each gen of an online owner adds one drop to its pile (one item entity on top of
  the gen, up to `max-pile`), so many gens don't flood the world with item entities.
- **Stacking** (`stack:` in config.yml): right-click your gen with more gens of the same tier to put them all in
  that one block, up to `stack.max` and your free slots. A stack of N drops N at a time onto one pile, counts as
  N gen slots, upgrades all N at once (upgrade cost × N) and is picked up whole. Right-click with an empty hand
  shows the stack size.
- **Labels** (`holograms:` in config.yml): a floating text above every gen with the owner, tier, stack size and
  what it drops (one non-persistent text display per gen while its chunk is loaded, seen from `view-range` × 64
  blocks). The gen item lore is `gen-item` in gens.yml (`{plain}` = tier name without bold, `{drop}` = drop name).
- Gens are protected from explosions, pistons and mobs. Where players may place them (plots, claims) is left to a
  land plugin; spawn is WorldGuard `build deny`.

**Credits and store**
- Credits are the paid currency, kept in their own `credits` table in gens.db and never reset (prestige included).
  They are bought on **store.gensrush.net** (Tebex project 1935724, category "Credits" 3518416; site in
  `IdeaProjects/gensrush-store`). Each Tebex package runs `gensadmin credits give {username} <amount>` on server
  "GenRush" through the Tebex plugin (`tebex-bukkit`, set up with `/tebex secret <key>`). The player must have joined once.
- `/store` (Credit Shop, `store.yml`) sells ranks (with upgrades: pay the difference) and Collector Hoppers for Credits.
- Discord: the GensRush bot (separate repo `gensrush-bot`) is reached through `discord/DiscordBridge`, config.yml `discord:` (url + shared key). It carries in-game chat to #game-chat and back, joins / quits, server status, `/link` codes and each linked player's rank for their Discord role.

**Collector Hopper** (`config.yml` collector)
- A placeable hopper item (`/collector buy` or the `/gens` menu, up to `max-per-player`). Gen drops that flow into
  it (water streams, falling onto it) are stored inside it: `base` + `per-upgrade` per upgrade (money, kept on the
  item). Right-click opens it (sell, upgrade); breaking it sells what's inside and gives it back. `/sell` empties all
  of a player's hoppers. Gen drops stack on the gen while they lie there and fall as new items once they flow away.

**Islands** (`config.yml` islands, `/island`, `/is`)
- `/island` makes your own island in the void world `islands` (a paste of `builds/island.schem`, from
  `tools/island-builder`) and takes you there; after that it opens the island menu (`islands.menu`: teleport,
  members, set home, invite, gens, leave / delete). `/island members` shows everyone's head; the owner
  shift-right-clicks a member to remove them (`islands.members-menu`). Gens and collectors can only be placed on
  islands (`worlds: ["islands"]`).
- Every island is a fixed square (`size`, 101 blocks) shown with a world border. Islands sit on a grid
  (`spacing` apart). Only the owner and members build there; nobody else can build anywhere in that world, and
  players who aren't on their own island are sent home (`genrush.island.bypass` skips both).
- `/island invite <player>` → `/island accept` (up to `max-members`). `/island kick` and `/island leave` give
  that member's gens and collectors on the island back to them. `/island delete confirm` (only with no gens or
  collectors on it) clears the whole square and frees the spot. `/island sethome`, `/island info`.
- Falling below `void-y` takes you to your island home. Mobs don't spawn naturally there and explosions don't
  break blocks. Gens only drop while their chunk is loaded, so someone has to be near them.

**Mine and farm** (`zones.yml`)
- Walk in from spawn: east over the bridge into the cave (mine: an open hall with a flat ore floor 3 deep and ore
  walls), west to the fields (farm: crops need no water, the farmland never dries out).
- `/mine` and `/farm` open a menu to pick the ore / crop. Every spot in that area then shows as your pick, only for
  you (fake blocks sent with PacketEvents; on the server the spots are air).
- Hitting a spot with your tool breaks it instantly and puts the item in your backpack. It comes back for you
  after `regen-seconds` (crops grow back through their stages). Other players' mining doesn't affect yours.
- Players inside the mine or farm don't see each other in the world; they stay in the tab list.
- One field can be both (`spots-from: farm` on the mine): you see ores while your tool is a pickaxe and crops while
  it is a hoe. Switching the tool, `/mine`, `/farm` or picking an ore / crop flips the field. The live server
  does this with the wheat field of the Cherry Farm spawn.
- `/sell` (`/sellall`, `/sell all`) sells the backpack together with gen drops in the inventory.

**Tool** (`tool.yml`)
- Everyone gets one tool in hotbar slot `slot` (on join and respawn). It can't be dropped, put in chests or lost.
  It is a pickaxe in the mine and a hoe in the farm: it switches by itself, or with the button in its menu.
- Every block gives tool XP and Tokens (`per-block`). Tool levels (`levels.xp-formula`) unlock enchants.
- Right-click (or `/pickaxe`): the enchants of the current mode, bought with Tokens (left +1, right +10, shift max).
  Pickaxe and hoe each have their own 22 enchants (unlocked by tool level 1-50). Types: `effect` (speed, night vision,
  jump boost), `fortune` (more items), `token_finder`, `token_boost` (+% Tokens), `merchant` (money of many blocks
  at once), `wisdom` (tool XP), `experience` (player Level XP), `area` (break a layer / sphere / line / square),
  `regrowth` (crops grow back sooner), `cashout` (sells the backpack), `key_finder`. Area blocks give
  `area-weight` XP / Tokens each.
- Key Finder enchants (Common, Rare, Epic, Legendary; `keys:` in tool.yml) store found keys on the player (`/keys`)
  until crates exist. Then give each key_finder enchant `commands:` (the crate plugin's give command) and they
  hand out real keys instead.
- Backpack (`/backpack`): holds `base` items plus `per-upgrade` per upgrade (bought with Tokens). When it's full
  nothing breaks until you sell. `/autosell` (permission `genrush.autosell`, for ranks) sells as you break instead.

**Prestige** (`config.yml` prestige; the name "rebirth" is kept free for a later, bigger reset)
- Level (`config.yml` level): your own level, separate from the tool level. Every block mined or farmed gives XP.
  Shown in chat (`[P0] [Level]`).
- `/prestige` costs money (`cost-formula`), needs a Level (`level-formula`: 10, 15, 20, 25...) and resets nothing. Each prestige adds `sell-bonus` to the sell
  multiplier and unlocks the ores / crops whose `prestige:` is that number.

**Ranks, chat, tab** (`config.yml` chat, LuckPerms, TAB, ItemsAdder)
- Ranks (LuckPerms groups, by weight): Spirit, Golem, Wyvern, Phoenix, Dragon (buyable, each inherits the one below), Builder,
  Helper, Mod, Admin, Owner. Buyable ranks give `genrush.autosell` and `genrush.sell.<rank>` / `genrush.slots.<rank>`.
- Every rank has a badge image (`tools/badges`: draws the badges and the GenRush logo into an ItemsAdder content folder,
  font `genrush:badges` / `genrush:logo`).
- GenRush formats chat itself: `chat.format`: `[P<prestige>] [<Level>]`, the badge (by LuckPerms primary group,
  `chat.ranks`), the name in the rank colour. TAB shows the badge and name colour in tab and above heads, the logo
  in the tab header and the sidebar scoreboard. The TAB files are kept in `server/TAB/`.
- PlaceholderAPI: `%genrush_<name>%` with balance, tokens, level, xp, xp_needed, xp_percent (Level), tool_level, tool_xp_percent, prestige, multiplier, keys, keys_<key>, credits, collector, collector_stored, collectors,
  stored, capacity, backpack, gens, slots, mine, farm, badge, group (`_raw` for plain numbers).

**Spawn** (`config.yml` spawn): `/spawn`, players join and respawn there, falling into the void sends them back, no
hunger.

## Files

| File | What's in it |
|---|---|
| `config.yml` | spawn, islands (size, grid, build, home, members), prestige (cost, Level, bonus, menu), chat format and rank badges, drop interval, pile size, gen price, slots, sell bonuses per rank, the `/gens` menu, messages |
| `gens.yml` | the 30 gen tiers: gen block, upgrade cost, drop item and its sell value |
| `zones.yml` | the mine and farm: area (min / max), marker block, spawn, regen time, menu, and the 12 ores / crops each (block, item, value, prestige) |
| `tool.yml` | the tool: levels, XP / Tokens per block, backpack, item look, the pickaxe and hoe enchants, menus, messages |
| `zones/<zone>.bin` | the zone's spots, made by `/gensadmin zone scan` |
| `builds/*.schem` | builds for `/gensadmin paste` |
| `gens.db` | SQLite: placed gens, Collector Hoppers, bought slots, profiles (prestige, picked ore and crop), tools (JSON: level, XP, Tokens, enchants, backpack) |

Gen items, drops and mine / farm items carry a PDC tag (`genrush:gen`, `genrush:drop`, `genrush:res`), so prices
always come from the current config. Don't renumber gen tiers or rename zone choices once players have them.

## Setting up the world

1. Void world: `level-type=minecraft:flat`, `generator-settings={"layers":[{"block":"minecraft:air","height":1}],"biome":"minecraft:plains"}`.
2. Generate the build (`tools/world-builder`), copy `out/genrush_world.schem` to `plugins/GenRush/builds/`.
3. `/gensadmin paste genrush_world -320 48 -128 world air` (about 20 s; `/gensadmin paste status` shows progress; `air`
   also clears what the build leaves empty, for re-pasting a changed build).
4. `/gensadmin zone scan mine reset` and `/gensadmin zone scan farm reset`: the marker blocks (sponge / wet sponge) become
   spots (`reset` drops the old spots).
5. `allow-flight=true` in server.properties: players stand on fake blocks (the mine floor), which the server would
   otherwise kick as flying. It doesn't let anyone fly.
6. WorldGuard on `__global__`: build, pvp, mob-spawning, fall-damage, leaf-decay... deny.

To add spots later, place marker blocks inside the zone's min / max and scan again (old spots are kept).

## Server plugins

Vault, EssentialsX, PacketEvents (required); LuckPerms (H2, its own groups), PlaceholderAPI, TAB, ItemsAdder + ProtocolLib
(rank badges and logo), WorldEdit, WorldGuard, ViaVersion / ViaBackwards.
ItemsAdder: copy `tools/badges/out/genrush` to `plugins/ItemsAdder/contents/` and run `/iazip`. The pack is served
on the game port (`simple_self_host`, `server_address: <ip>:<port>`).

## Permissions

| Permission | |
|---|---|
| `genrush.admin` | `/gensadmin`, break anyone's gen |
| `genrush.slots.<key>` | extra slots from `config.yml` `slots.permissions.<key>` (best one counts) |
| `genrush.autosell` | `/autosell` (give it to ranks) |
| `genrush.sell.<key>` | sell bonus from `config.yml` `sell-multipliers.<key>` (best one counts) |

## Commands

| Command | |
|---|---|
| `/gens` (`/gen`, `/generators`) | menu |
| `/gens buy [amount]` / `slots` / `upgradeall` | what the menu buttons run |
| `/sell` (`/sellall`, `/sell all`) | sell the backpack, gen drops and mine / farm items |
| `/pickaxe` (`/pick`, `/hoe`, `/enchants`) | tool menu; `/pickaxe switch [pickaxe / hoe]` (`/tool` is WorldEdit's) |
| `/backpack` (`/bp`) | backpack menu; `/backpack upgrade` |
| `/autosell` | toggle autosell (needs `genrush.autosell`) |
| `/tokens [player]` | Tokens |
| `/store` (`/shop`, `/donate`) | the Credit Shop |
| `/credits [player]` | Credit balance |
| `/link` | code to link the account in Discord (`/link <code>` there), `/unlink` |
| `/discord` (`/dc`) | the Discord invite |
| `/collector` (`/hopper`) | your Collector Hoppers; `/collector buy` buys one |
| `/gensadmin credits <give|take|set> <player> <amount>` | change Credits (Tebex uses `give`) |
| `/gensadmin collector <player> [amount] [upgrades]` | give Collector Hoppers |
| `/keys [player]` | keys found by Key Finder enchants |
| `/mine`, `/farm` | pick your ore / crop; `/mine tp`, `/farm tp` go there |
| `/island` (`/is`) | the island menu (makes your island the first time); `home`, `members`, `sethome`, `invite <player>`, `accept`, `kick <player>`, `leave`, `info`, `delete [confirm]`; admins: `tp <player>` |
| `/autoprestige` (`/ap`) | toggle auto prestige (permission `genrush.autoprestige`, everyone by default) |
| `/prestige` (`/pres`) | prestige menu (`/prestige confirm` prestige) |
| `/spawn` | back to spawn |
| `/gensadmin give <player> <tier> [amount]` | gen items (crates, store) |
| `/gensadmin setslots <player> <amount>` | set bought slots |
| `/gensadmin prestige <player> <amount>` | set prestige |
| `/gensadmin tokens <player> <amount>` | set Tokens (`+n` / `-n` adds) |
| `/gensadmin level <player> <level>` | set the player's Level |
| `/gensadmin toollevel <player> <level>` | set the tool level |
| `/gensadmin tool [player]` | give the tool again |
| `/gensadmin setspawn` | spawn where you stand |
| `/gensadmin zone scan <zone> [reset]` | turn the zone's marker blocks into spots (`reset`: forget the old ones) |
| `/gensadmin paste <file> <x> <y> <z> [world] [air]` / `paste status` | paste a build from `builds/` (min corner at x y z) |
| `/gensadmin reload` | reload config.yml, gens.yml, zones.yml, tool.yml and store.yml |

## Code

`dev.slotmc.genrush`: `GenRush` (setup, Vault, reload), `Database` (SQLite on one writer thread), `Commands`,
`Profiles` (prestige, picked ores / crops), `Spawn`.
`gen/`: `Gen` (a placed gen), `Tiers` (gens.yml, gen and drop items), `Gens` (placing, upgrades, drop task, slots,
selling, protection).
`zone/`: `Zone` (an area and its spots), `Choice` (an ore / crop), `Zones` (per-player views, breaking, regrow,
hiding players, menus, scan), `ZonePackets` (PacketEvents: cancels digs on spots, rewrites block updates; same idea
as SlotCore's MinePackets).
`tool/`: `ToolData` (a player's tool, saved as JSON), `Enchant` (one enchant from tool.yml), `Tools` (XP, Tokens,
backpack, breaking with enchants, buying, the item and keeping it), `ToolMenus` (tool and backpack menus).
`Chat` (chat format with rank badges), `Placeholders` (PlaceholderAPI expansion).
`build/`: `Schematic` (Sponge .schem reader) and `Paster` (pastes over several ticks), from SlotCore.
`util/` is copied from SlotCore (`Menu`, `Items`, `Text`, `Num`, `Formula`).
