# HoroNet 0.17 — cable bundles and the server cabinet (design contract)

User decisions (2026-12-12): the cabinet is **1 block**, **patch cords may run to another cabinet a few blocks
away**; only **network devices** go inside; in a bundle a device picks its cable **automatically**.
Protocol `registrar("16")`, `mod_version` 0.17.0. Player text in lang keys (uk_ua natural + en_us).

## Phase A — cable bundles and cable-to-device visuals (first, separate commit)

- Keep the block id `horonet:cable`. One cable block holds several **strands**, one per `DyeColor` (a colour cannot
  appear twice in one block). Store `Map<DyeColor, sideMask>` in a `CableBlockEntity`; strand = colour.
- **Migration:** existing worlds have cable blocks without a block entity (old blockstate COLOR + six SIDES).
  Create the entity from the old state the first time it is needed (load/tick/scan); never lose a cable. Keep the
  old properties in the state definition if required for loading.
- Placing a cable item into a cable block adds its strand; dyeing and breaking act on the **strand aimed at**
  (server computes it from the `BlockHitResult`). Breaking the last strand removes the block; drops are exact.
- **Rendering:** `IDynamicBakedModel` + `ModelData` (baked into the chunk mesh, no block entity renderer). 1 px
  strands fit inside the current 4x4 px core, ordered by colour so they never z-fight; a single strand keeps the
  current thick look.
- **Device connection:** a strand joins an adjacent device face automatically when exactly one colour there touches
  that face. When several do, sneak + empty-hand right-click on the cable cycles which colour plugs into the
  device (saved in the entity). Unselected strands pass by.
- **No more floating cables:** the arm towards a device extends past the block border up to the device model's
  surface (use `DeviceLookData` hitboxes, per facing), with a small plug at the end, so it touches the model.
- `engine/CableScan`: `visited` keyed by (position, colour); traversal stays within one colour; 2 ends = link,
  3+ = invalid, length limit and unloaded handling per strand as today.

## Phase B — server cabinet `horonet:cabinet`

- One block, `HORIZONTAL_FACING` (front = glass/mesh door that swings like the other doors via `Lids`), custom
  model. **4 slots** (horizontal shelves). Accepted: router, switch, DHCP server, DNS server. Right-click the front
  with such a device item installs it; sneak + empty hand on a shelf removes it. Right-click a shelf opens that
  device's normal window.
- **Identity:** a standalone block stays `b<pos>`; an installed device is `b<pos>:<slot>`. Never invent fake
  BlockPos values. Every place listed in the scout report (engine, `DeviceIndex`, `DeviceUi`, payloads, `Lids`,
  `Access`, `Cli` session keys, ME links by IP) must address devices by (pos, slot) with slot = -1 for blocks.
  Every device has its own MAC, stored with its data.
- **Data travels with the item:** removing a device (or breaking the cabinet) keeps its config, MAC and hostname;
  installing or placing that item restores them. (Before 0.17 breaking a block lost them.) The item component holds
  only a record id, kind and hostname; the data, with its passwords and keys, is server saved data and is taken out
  once, so a copied item is a fresh device.
- **Back face ports** (visible markings): per shelf one row with the device's ports (router/switch 6, servers 1);
  a bottom row of **uplink** ports, one per cable colour that enters the cabinet's back face (max 4, colour order).
- **Highlight** (client only): aim at a port from behind -> thick outline drawn as thin cuboid quads in
  `RenderHighlightEvent.Block` (cancel the vanilla outline): **green** = free, **yellow** = occupied. Occupancy is
  synced through the block entity update tag.
- **Patching:** click a port, then another (server side, from the `BlockHitResult` of `useWithoutItem`; no
  payload). First selection kept per player for 30 s. Second port may be in the same cabinet or another one within
  **8 blocks**, same owner, both free. Sneak-click an occupied port disconnects. Clear feedback in the action bar.
- **Cords** are drawn by the cabinet renderer as a short coloured bezier strip; grow the render bounding box to
  cover both ends.
- **Engine:** a patch cord is a `CableScan` edge between two port refs (no cable block); an uplink port joins its
  colour strand, so device port -> cord -> uplink -> strand forms one segment. Cords count 1 block per cord toward
  the segment length limit. Breaking a cabinet or removing a device drops its cords.

## Quality bars
No item or config loss, chunk-safe (`isLoaded`), server-authoritative, payload/flood limits, no per-tick world
scans, text fits (`TextFit`), inventory key closes screens (`ScreenKeys`). Guide chapter and docs updated.

## 0.17.1 follow-up (cables and patch cords)

- **Strands are 2x2 px** (single: centred 7..9, hit box 4x4; bundle: 8x8 core of 4x4 lanes, one per colour, see
  `tools/textures/cable_layout.py` -> `net/CableLayoutData.java`). `CableGeometry` picks the aimed strand by ray. A lone strand next to a bundle steps sideways into its colour lane (4 px from
  the centre), so single and bundle blocks meet without a jump.
  `tools/textures/preview_cables.py` draws cross-sections, corners, T and the plug on every device kind and lists
  coplanar faces of different colours (must be none).
- **Patch cords** (`client/PatchCord`): RJ45 plug (contacts, body, latch, two-step boot) in each port, a 2 px octagonal
  cord leaving the back face straight, sagging like a hanging cable (sag grows with length, capped), pushed out of
  both cabinets, light sampled along the cord, colour = uplink colour or a neutral blue. Meshes are cached per cord.
- **Auto-route** (`net/CableRouting`, server only, no payload): cable in hand, click a device port or a cabinet back,
  then another port or a loose cable end within 30 s. A* with corner and crossing penalties, 30 000 node cap,
  search box = ends +- 8. Atomic (rollback), one cable item per cell, creative free, never plugs into a third port or
  joins a strand of its own colour (except the goal). Refusals are action-bar messages (`horonet.route.*`).

