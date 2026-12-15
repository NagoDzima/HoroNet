# HoroNet 0.18 — free wires (design contract)

User request: besides the existing block cables (kept unchanged), a second way to lay network cable: **free wires**
between arbitrary points, like wires in Create: RedWire (face to face, waypoints on any surface, route preview).
Protocol `registrar("17")`, `mod_version` 0.18.0. Player text in lang keys (uk_ua natural + en_us).

## Behaviour
- New item `horonet:wire` (one item per `DyeColor`, same colouring approach as cables). Recipe cheap (cable + string).
- **Start:** right-click a network port with a wire in hand: a standalone device face (any face that is a port) or a
  cabinet **shelf** port from the exact hit position. Cabinet uplinks are NOT valid wire endpoints. The server remembers it per player for 30 s and
  confirms in the action bar. Sneak + right-click in the air cancels.
- **Waypoints:** sneak + right-click any block face adds a waypoint at the exact hit point, snapped to 1/16 block and
  pushed 1/16 out of the surface (wire radius). Max 16 waypoints. Straight segments between points, any angle.
- **Finish:** right-click a second free port. All-or-nothing validation, the player sees the reason in the action bar:
  same dimension, both ports free (not used by a cable, cord or another wire), total polyline length <= engine cable
  length limit, no segment passes through a solid block (ray / clip checks against collision shapes, ignoring the
  start/end port blocks' own faces), chunks loaded, cost = ceil(length) wire items (creative: free), refunds on removal.
- **Draft preview:** the player's own in-progress line (start -> waypoints -> aimed point) is drawn client side, green
  when valid so far, red when the next segment would be refused. S2C `WireDraft(points)` payload (cap 18 points).
- **Remove:** aim at a wire (client highlight outline of the aimed segment) and sneak + right-click with an empty
  hand. The **client names the wire**: C2S `WireRemove(uuid, segment)`; the server looks the uuid up in a `WireIndex`
  (uuid -> endpoint position, filled on block entity load, cleared on unload, like `DeviceIndex`), validates that the
  player is within reach of that segment, has rights (wire owner, or `canConfigure` of an endpoint device), passes
  the flood guard, removes the wire and gives back exactly what was paid (`paid` stored on the wire; wires placed
  in creative refund nothing). Breaking an endpoint device or a cabinet (or removing a shelf device) removes the
  wires on those ports and drops the items.
- **Creation rights:** both endpoints need `canConfigure`, the same rule as cabinet patching.
- **Draft cleanup:** the server sends an empty `WireDraft` on timeout, cancel, logout and dimension change.
- A block placed later across an existing wire is allowed (documented, no scans).
- **Look:** 2x2 px square-section colour tube lying 1/16 off surfaces, mitred joints at waypoints, no sag (the user
  likes taut wire along walls), tiny dark plug at each end, normal cutout shading with light sampled at the segment.
  Wires have no collision and no block: you can walk through and build next to them.

## Data and engine
- A wire = `{uuid, owner, colour, paid, endpoint A (device key + port or cabinet uid + port), endpoint B, points[]}`.
  Points are stored as **integers in 1/16 block units** (exact two-sided comparison after NBT round trips).
- **Port occupancy is per port number, not per face.** Hosts have one NIC: a cable on the north face plus a wire on
  the east face would give one NIC two links. Write ONE helper (e.g. `Ports.occupied(level, portRef)`) that checks
  block cables, cabinet cords and wires together and use it everywhere: `CableBlock.plug` choice, `CableRouting`,
  cabinet `Patching`, the wire item. `CableScan.nicFace` must count a wire as the host's NIC.
- **Storage:** inside the block entities of both endpoints (standalone `NetDeviceBlockEntity` / `CabinetBlockEntity`),
  each keeps the wires it ends. Save/load via NBT; the two sides are validated against each other on load like the
  cabinet patch cords (partner exists, same wire uuid, points match), otherwise dropped. Update tag syncs the
  polyline (no secrets). Do not use global state keyed only by position.
- **Rendering:** NOT in block entity renderers (view-distance limit, EntityCulling hides block entities whose block is
  not visible). Each endpoint BE syncs its wires through its update tag into a client `WireCache`, deduplicated by
  uuid; a `RenderLevelStageEvent` renderer (stage after block entities; verify the stage enum and buffer handling
  in the 21.1 sources) draws the cache with an entity cutout render type, frustum-culling each segment, cached
  meshes. A wire stays visible when only one end is loaded. Never read the level off-thread.
- **Engine:** in `engine/CableScan` a wire is an edge between its two port refs (like a cabinet cord, no cable
  blocks); its length counts toward the segment length limit. A port used by a wire is "occupied" for cables, cords
  and other wires (the cabinet port highlight turns yellow for it).
- **Chunks:** a wire whose other end is unloaded behaves like an unloaded cable (state UNLOADED / link down), no
  world access to unloaded chunks.

## Quality bars
Server-authoritative (the client never decides geometry validity), payload caps and flood guard on interactions, no
per-tick scans, exact-once drops, no item loss on failure, world saves with wires, GameTest for: route validation
(blocked segment, too long, not enough items, occupied port), link appears in the engine, removal and refunds,
save/load round trip, endpoint broken. Text fits, lang in both languages, guide paragraph in the networking chapter,
README 0.18.0 entry (Ukrainian) **including the 0.17.1 notes copied in** (0.17.1 is never published on its own; the
publish workflow takes only the current version's README section), CLAUDE.md section.
Provide a wire preview image (straight run, waypoint corner, wall-hugging run, cabinet shelf port) and look at it.

## As built (0.18.0)
- Server: `net/wire/` (`Wire`, `WireEnd`, `WireStore`, `WireIndex`, `WireRules`, `WireGeo`, `Ports`, `Wires`, `WireItem`).
  Creation and removal logic is in `Wires.create` / `Wires.onRemove` / `Wires.removeWire`; the packet handlers are thin.
- Client: `client/WireCache` (cache by uuid, holders refcounted), `client/WireMesh` (mitred 2x2 px tube, plugs, light
  sampled per segment every 10 ticks, per-group frustum culling), `client/WireClient` (`RenderLevelStageEvent`
  AFTER_BLOCK_ENTITIES with a manual `endBatch`, draft preview, aim and outline, removal input).
- Items: 16 `horonet:wire_<colour>` (one grayscale texture tinted per colour), recipes in `data/horonet/recipe/wire_*.json`
  (cable + string -> 4 gray wires; wire + dye -> that colour), tag `horonet:wires`. Generator: `tools/textures/gen_wires.py`.
- Preview: `python tools/textures/preview_wires.py` -> `branding/models/preview_wires.png` (mirror of `WireMesh`).
- Protocol `registrar("17")`.

