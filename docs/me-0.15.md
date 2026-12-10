# HoroNet 0.15 — ME storage system over the network (design contract)

An item storage + autocrafting system in the spirit of "ME" systems, built **on top of the HoroNet IP network**:
every ME block is a normal network host (`NetDeviceBlockEntity`, wired or Wi-Fi, IP config, owner, password, CLI,
device window), and all ME traffic is network traffic: it needs links, addresses, routes, and passes ACLs.
Package root `io.github.horonet.me`. Code/comments English, player text in lang keys (uk_ua natural + en_us).
Protocol `registrar("13")`, `mod_version=0.15.0`. Never mention third-party product names in player text.

## 1. Network integration
- New `Proto.ME` (ACL keyword `me`). All ME requests (drive ↔ controller, terminal ↔ controller, bus ↔ controller,
  crafting) are checked with `NetEngine.reach(src, dst, Proto.ME)` (background checks must not count ACL hits —
  use the existing no-hit path).
- New `Kind`s (all hosts): ME_CONTROLLER, ME_DRIVE, ME_TERMINAL, ME_CRAFTING_TERMINAL, ME_IMPORT_BUS (directional),
  ME_EXPORT_BUS (directional), ME_PATTERN_PROVIDER (directional), ME_ASSEMBLER, ME_CRAFTING_CPU.
- **ME controller** = the "storage server". One grid per controller. Other ME devices join a grid by config
  `me server <IP|name>` (resolved via the device's DNS) — like pointing a client at a server. A device whose
  controller is unreachable shows why (trace reason) and does nothing. Owner rule: a device joins a grid only if
  same owner, or the controller has `me allow <player>` / `me public on`.
- Controller CLI/GUI: `show me status` (drives, cells, bytes used/total, types, external storages, CPUs, jobs),
  `me storage add <IP|name> [priority N]` / `me storage remove …` for external storages = existing **storage
  interfaces** (chests etc.; same-owner or `shared`), `me public on|off`, `me allow|deny <player>`.
- Grid state is server-only, cached in the controller BE, rebuilt when the network topology/config changes or
  every 40 ticks; item aggregation is incremental (per-source change counters), not a full rescan per tick.

## 2. Storage
- **Storage cells** (items, stack size 1): `storage_cell_1k`, `_4k`, `_16k`, `_64k` (+ crafting components
  `storage_component_*`). Capacity in bytes: 1k = 1024 … 64k = 65536; each stored item counts 1 byte per 8 items
  (rounded up) + 8 bytes per distinct type; max 63 types per cell. Contents keyed by exact item + components.
- Cell data lives in a level-independent `SavedData` (overworld data storage) keyed by a UUID stored on the item in
  a custom `DataComponentType` (`horonet:cell_id`, plus a small cached summary component for the tooltip:
  bytes used, types). Never put the full contents on the ItemStack (packet/NBT bloat). A cell without an id gets
  one when first inserted into a drive. Copying a cell in creative shares its data (acceptable, documented).
- **ME drive**: 10 cell slots (real Container/menu, hopper-safe), LEDs per slot in the model/texture state
  (blockstate or BER, cheap). Removing a cell while a job reserves items from it must not dupe: reservations are
  re-validated on extraction.
- **External storage**: storage interfaces registered on the controller (priority); inserted items go to the
  highest-priority source with room (cells: types/bytes; external: `insertItem` simulate first).
- Every insert/extract goes through one transactional API (`MeGrid.insert(stack, simulate)`,
  `extract(key, count, simulate)`) — simulate first, then commit, return the remainder; no dupes on partial
  failures; thread: server thread only.

## 3. Terminals
- **ME terminal**: searchable aggregated list (virtual slots, scroll, 9 columns adapting to screen size), counts
  abbreviated (1.2k, 3.4M), sort by name / count / mod (asc/desc), search box (text, `@mod`, `#tag`), optional
  "sync search with JEI/EMI" toggle. Click behaviour like familiar storage terminals: left = take stack, right =
  take half, shift-left = to inventory, clicking with a held stack inserts it, shift-click from player inventory
  inserts, middle-click (creative-like) = open craft dialog if craftable. Craftable entries marked.
- **ME crafting terminal**: + 3×3 crafting grid refilled from the grid on shift-craft; JEI/EMI recipe transfer
  ("+") fills the grid from ME storage (extend existing `compat/jei/PullingTransferHandler`, `compat/emi`).
- **Tablet app "Storage"** on the Desktop: opens the ME terminal remotely when the tablet reaches its configured
  controller (`me server …` in the tablet), range-unlimited but needs the network path.
- Client sync: server sends a full list on open then deltas (changed keys + counts) at most every 4 ticks; lists
  capped/paginated in the payload (≤ 1 MiB per packet); client keeps a sorted view.

## 4. Buses
- **Import bus** (faces an inventory): every N ticks (speed by config/upgrade, default 8 items / 20 ticks) pulls
  items (filter: 9 ghost slots, whitelist/blacklist, empty = all) into the grid.
- **Export bus**: pushes filtered items from the grid into the faced inventory; option "craft if missing".
- Both: ghost filter slots in their device window panel (menu-based), CLI `filter add <item>`, `mode
  whitelist|blacklist`, `speed …`.

## 5. Autocrafting
- **Blank pattern** → encoded **pattern** item (data component: type CRAFTING with 3×3 inputs + output resolved
  from the recipe, or PROCESSING with inputs list → outputs list, substitutes on/off). Encoding in the crafting
  terminal's "Patterns" tab (3×3 grid / processing lists, JEI/EMI "+" can fill it).
- **Pattern provider** (directional, 9 pattern slots): exposes its patterns to the grid. For CRAFTING patterns it
  needs an **assembler** adjacent (or linked on the network) to craft; for PROCESSING patterns it pushes inputs
  into the inventory it faces (furnace, machine from other mods via item capability) and expects outputs back
  through the grid (import bus, or the provider accepting returned items from that inventory's output).
- **Assembler**: crafts one pattern at a time (configurable speed), output goes back to the grid.
- **Crafting CPU** (`me_crafting_cpu` with tiers via block variants or config: storage 1k/4k/16k/64k bytes,
  co-processor threads 1–4): runs one job each. Jobs: request item+amount from a terminal → server computes a
  plan (recursive, uses stock first, detects missing items and cycles, depth/time limits off-thread-safe: compute
  on server thread in bounded steps) → preview screen (needed / to craft / missing, CPU choice, bytes) → start →
  items reserved and pushed step by step → progress screen (per-item remaining, cancel returns items).
- CLI: `show me jobs`, `me craft <item> <count>` (from a PC/tablet with network path), `me cancel <job>`.
- Scenario controller: new action "craft N of item via ME <controller>" and trigger "ME stock of item below/above"
  (through `Telemetry`/`Control` hooks).

## 6. Blocks/items/resources
Textures in the existing style (generator `tools/textures/gen_textures.py` / `gen_assets.py` — extend them), models,
blockstates (directional where noted, drive slot LEDs), recipes (mid/late-game: quartz/amethyst/redstone/gold/
diamond tiers), loot tables, pickaxe tag, guide chapters (ME overview, cells & drives, terminals, buses,
patterns & autocrafting, troubleshooting).

## 7. Work packages
- **ME-1 (storage)**: Proto/Kind additions, registry, controller, drive, cells (SavedData + components), grid API,
  external storages, terminals (+ crafting terminal, JEI/EMI transfer), tablet app, buses, CLI/GUI panels
  (extend `net/cli` and `client/device` minimally via their extension points), scenario/telemetry hooks for stock,
  resources, guide, lang fragments in `lang-src/me1.*.json`.
- **ME-2 (autocrafting)**: patterns, encoding UI, pattern provider, assembler, crafting CPU, planner, job
  execution, craft dialogs, CLI, scenario craft action, export bus "craft if missing", resources, guide,
  lang fragments `lang-src/me2.*.json`.

### ME-1 as built (deviations and details)
- **Membership** is resolved by `MeWorld` per level every 40 ticks (or when a device / config changes) with the
  quiet reach check (no ACL hits). Explicit, counted `NetEngine.reach(…, Proto.ME)` happens when a player opens a
  terminal (block terminal: terminal → controller; PC / tablet: `MeWorld.link(…, explicit = true)`). Drive / bus
  traffic is not counted per operation (it would flood ACL counters).
- **Owner rule** is checked on the controller: `admits(uuid, name)` = no owner / public / same owner / allowed
  name. Terminal *use* is allowed to whoever may configure the terminal or whom the controller admits.
- **Priorities** are 0..100 from the CLI (the parser has no negative numbers); internally -100..100 are kept.
  Insert order: highest priority first, sources already holding the item first at equal priority; extract order is the
  reverse (lowest priority first).
- **Cells**: `MeCells` SavedData `horonet_me_cells` (overworld); empty cells are not saved; unknown (unparseable)
  item entries are kept verbatim so a removed mod does not wipe them. Components `horonet:cell_id` (UUID) and
  `horonet:cell_summary` {bytes, types}; the drive refreshes the summary every 10 ticks.
- **Drive**: a real `Container` (+ `IItemHandler` capability via `InvWrapper`), only cells, 1 per slot. FACING is
  the horizontal front (towards the placer), the front is not a network port. LEDs = block entity renderer
  (`RenderType.debugQuads`) driven by a 10-int `leds` array in the update tag. Every grid operation re-checks that
  the cell is still in the slot it was found in.
- **External storages**: `me storage add` targets must be storage interfaces the controller's owner may use
  (`usableBy`); re-resolved every 40 ticks; slot scans are staggered (every 20 ticks, at most 1024 slots);
  inserts / extracts are simulate → commit with the real result, mismatching extracted stacks are put back.
- **Terminal sync**: `MePayloads.ListSync` (≤ 256 entries per packet, `reset` on the first page of a full list),
  deltas from a grid listener flushed at most every 4 ticks; > 4096 pending changes fall back to a full list.
  Clicks: `MePayloads.Click` (flood guard 40 / s per player); JEI / EMI fill: `MePayloads.Fill` (9 positions ×
  alternatives, storage first, then the player's inventory). Closing returns the crafting grid to storage (the
  rest to the player).
- **PC / tablet**: the `me server` target of non-ME hosts lives in `MeHostLinks` (SavedData `horonet_me_hosts`).
  Desktop app "Storage"; the remote terminal has no crafting grid. A PC terminal closes when the player walks
  further than `openRange` from the PC, a tablet terminal when the tablet leaves the inventory.
- **Buses**: right-click opens the filter window (ghost slots never take items); the device window is behind its
  "≡" button (as for drive and terminal). Defaults from server config `me.busInterval` (20) and `me.busItems` (8).
  Export with an empty whitelist exports nothing.
- **Telemetry**: `Proto.TELEMETRY` to a controller reads value = fill 0..15 and raw = stock of the item (or of all
  items), so scenario rules can trigger on ME stock.
- Not in ME-1: JEI / EMI "show recipe" keys over the virtual list, cell partitioning, fuzzy matching.

## 8. ME-2 hooks
All in `io.github.horonet.me`, server thread only.
- `MeHooks.setCrafting(MeHooks.Crafting)` at mod construction. The interface defaults do nothing:
  - `Set<MeKey> craftables(MeGrid grid)`: craftable keys; terminals show them with "+" (count 0 allowed) and the
    `craftable` flag. Called on every terminal flush, so **cache it** per grid.
  - `long craftablesVersion(MeGrid grid)`: bump when `craftables` changes; terminals then resend the full list.
  - `boolean openCraftDialog(ServerPlayer, MeTerminalMenu, MeKey)`: middle click on a craftable entry.
  - `boolean requestCraft(MeGrid, MeKey, long amount, BlockPos requester)`: an export bus with `craft on` found no
    stock (at most once per bus operation).
- Storage API: `MeGrid.insert(ItemStack, boolean simulate)` → remainder, `insert(MeKey, long, boolean)` →
  accepted, `extract(MeKey, long, boolean)` → taken, `extractStack(MeKey, int, boolean)`, `spill(ItemStack)`
  (insert or drop at the controller), `count(MeKey)`, `entries()`, `members(Kind)`, `addListener(MeGrid.Listener)`.
  Grid of a device: `MeDeviceBlockEntity.grid()` (null when offline); controller: `MeControllerBlockEntity.grid()`.
- New ME devices extend `MeDeviceBlockEntity` (gets `me server`, membership, `show me`, the sync `me` compound;
  hooks `saveMe` / `loadMe` / `writeMeSync` / `showMeLines`), implement `MeUsable` for right-click and use
  `MeBlocks.Plain` / `MeBlocks.Bus`. Kinds ME_PATTERN_PROVIDER, ME_ASSEMBLER, ME_CRAFTING_CPU exist already (their
  `horonet.kind.*` lang keys are in `lang-src/me1.*.json`).
- CLI: `CliExtensions.register(Predicate<Kind>, spec, handler)` / `registerPc(spec, handler)` before the first
  command runs (e.g. from your registry's `register`).
- Terminal: `MeTerminalMenu.CLICK_MIDDLE` goes to `openCraftDialog`; `MeTerminalMenu.grid()` is the grid the menu
  uses. Guide: the contents page of `ManualScreen` is full; ME-2 should add tokens to chapter `me` (or make the
  contents page scroll) instead of new chapters.
