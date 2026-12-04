# SlotGens

Generators for the SlotMC Gens server (Paper 1.21.4, Java 21). Players place generator blocks, the gens drop
items while their owner is online, the drops are sold for money, and the money upgrades gens and buys more
gen slots.

## Build & install

`mvn package` → `target/SlotGens-0.1.0.jar`. Needs **Vault** and an economy plugin (EssentialsX). Where players
may build (plots, islands, claims) is left to the land plugin: gens are placed through the normal block place,
so a protection plugin that cancels the place also stops the gen.

## How it plays

- `/gens` menu: buy a tier 1 gen, buy more gen slots, Upgrade All, sell.
- Place a gen item to place a generator. Only the owner (or `slotgens.admin`) can break it; breaking gives the gen
  item back at its tier.
- **Sneak + right-click** a gen to upgrade it one tier. **Upgrade All** upgrades every gen, lowest tier first,
  until the money runs out.
- Every `drop-interval-ticks` each gen of an online owner adds one drop to its pile (one item entity on top of
  the gen, up to `max-pile`), so many gens don't flood the world with item entities.
- `/sell` sells every gen drop in the inventory, times the best sell bonus.
- Gens are protected from explosions, pistons and mobs.

## Files

| File | What's in it |
|---|---|
| `config.yml` | drop interval, pile size, allowed worlds, gen price, slots (base, step, max, cost formula, per-rank bonus), sell bonuses per rank, the `/gens` menu, messages |
| `gens.yml` | the 30 tiers: gen block, upgrade cost, drop item and its sell value |
| `gens.db` | SQLite: placed gens (world, x, y, z, owner, tier) and bought slots |

Gen items and drops carry their tier in the PDC (`slotgens:gen` / `slotgens:drop`), so prices always come from
the current `gens.yml`. Don't renumber tiers once gens are placed.

## Permissions

| Permission | |
|---|---|
| `slotgens.admin` | `/gensadmin`, break anyone's gen |
| `slotgens.slots.<key>` | extra slots from `config.yml` `slots.permissions.<key>` (best one counts) |
| `slotgens.sell.<key>` | sell bonus from `config.yml` `sell-multipliers.<key>` (best one counts) |

## Commands

| Command | |
|---|---|
| `/gens` (`/gen`, `/generators`) | menu |
| `/gens buy [amount]` / `slots` / `upgradeall` | what the menu buttons run |
| `/sell` (`/sellall`) | sell gen drops |
| `/gensadmin give <player> <tier> [amount]` | gen items (crates, store) |
| `/gensadmin setslots <player> <amount>` | set bought slots |
| `/gensadmin reload` | reload config.yml and gens.yml |

## Code

`dev.slotmc.gens`: `SlotGens` (setup, Vault, reload), `Database` (SQLite on one writer thread), `Commands`,
`gen/Gen` (a placed gen), `gen/Tiers` (gens.yml, gen and drop items), `gen/Gens` (placing, upgrades, drop task,
slots, selling, protection). `util/` is copied from SlotCore (`Menu`, `Items`, `Text`, `Num`, `Formula`).
