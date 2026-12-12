# HoroNet 0.14 — real network model (design contract)

Everything in this file is the contract between work packages. Code and comments in English, player text via
lang keys (uk_ua + en_us). Package root `io.github.horonet`. NeoForge 1.21.1, mojmap, Java 21.
Protocol string in `network/Network.java` becomes `registrar("12")`, `mod_version=0.14.0`.

**Clean start.** The old `lan/` package (radius-based router, auto-joined chests, RouterScreen, ServiceScreen,
IpConfigScreen, RepeaterScreen, NetView, NetPull, NetActions, NetServices, RouterActionPayload, RouterSyncPayload,
ServiceActionPayload, ServiceSyncPayload, network/Ip) is deleted. Block ids `router`, `dhcp_server`, `dns_server`,
`repeater` (now the Wi-Fi repeater), `terminal`, `scenario_controller` are kept so placed blocks survive; their old
block-entity data is ignored (devices start unconfigured). Nothing joins a network by itself any more.

## 1. Physical layer

### Ports
Every network device is a block whose **faces are ports**. Face order for numbering: DOWN, UP, NORTH, SOUTH, WEST,
EAST (index 0..5).
- Router: 6 ports `Gi0/0`..`Gi0/5`.
- Switch: 6 ports `Fa0/1`..`Fa0/6`.
- Access point / Wi-Fi repeater: 1 wired port `Eth0` (any face) + radio.
- Host devices (PC, terminal, servers, storage interface, sensors, actuators, scenario controller): one NIC
  `Fa0`. Wired: the NIC uses the **first face (in face order) that has a cable**; other cabled faces are ignored
  ("port in use" in diagnostics). Wireless: NIC is a Wi-Fi card instead (config `wireless=true`), no cable used.
  The storage interface never uses its FACING face (that face touches the inventory).

### Cables
Block `horonet:cable`: thin pipe model, connects to neighbouring cables **of the same colour** and to device faces
that are ports. BlockState: 6 booleans (down/up/north/south/west/east) + `color` (DyeColor, default GRAY).
Right-click with a dye recolours that cable block. Item `horonet:cable` (crafted 6 at a time).
- A **cable segment** = connected set of same-coloured cable blocks. Its *ends* = (device, face) pairs touching it.
- Exactly 2 ends → a link between those ports. 1 end → port "unplugged". 3+ ends → **invalid segment, all its
  ports down** (log: "cable has more than two ends — use a switch"). Real Ethernet is point-to-point.
- Segment longer than `network.maxCableLength` (config, default 100 blocks) → link down ("cable too long").
- Unloaded chunks: a segment that reaches an unloaded chunk is treated as down.
- Cable colour matters only for joining cables; parallel runs need different colours.

**0.17 (bundles):** one block holds up to one strand per colour (`CableBlockEntity`). A segment is walked by
(position, colour); a device face sees only the strand plugged into it (first colour by default, sneak + empty hand
cycles). Dye and breaking act on one strand. Old cables migrate from their block state.

### Wi-Fi
- Access point (`horonet:access_point`): config SSID, security OPEN / WPA2 (pre-shared key 8..63 chars), channel
  1/6/11, radio on/off. Range `network.wifiRange` (default 24 blocks, spherical distance). It bridges wireless
  clients to its wired port (L2, untagged).
- Wi-Fi repeater (`horonet:repeater`): joins an upstream SSID+key like a client (must be in range of an AP or
  another repeater of that SSID), then rebroadcasts the same SSID/key with its own range. Chain depth ≤ 4; a
  repeater that would be deeper reports `horonet.wifi.chain_too_long` (not `not_found`).
- Wireless host: config `ssid` + `psk`. It associates to the strongest (nearest) radio broadcasting that SSID
  with matching key in range. Signal = 1 − distance/range, shown as bars. Wrong key → "authentication failed".
- Same-channel radios closer than 8 blocks: each loses 25 % effective range ("interference" in diagnostics).

## 2. Layer 2

- MAC: 48-bit, generated once per device (`0x02` locally-administered prefix + random), shown `0002.ab12.cd34`
  (Cisco format) or `02:00:AB:12:CD:34`.
- Switch ports: mode ACCESS (access VLAN, default 1) or TRUNK (native VLAN default 1, allowed list default all).
  Port shutdown flag. VLAN database: id 1..4094 → name (VLAN 1 "default" always exists; access to a VLAN not in
  the database = port inactive, like Cisco).
- Broadcast domains are computed with union-find over L2 nodes:
  - host NIC → node `H:mac`
  - switch → node `S:mac:vlan` per VLAN
  - router port untagged → `R:mac:port:0`; router sub-interface `Gi0/0.10` (dot1Q 10) → `R:mac:port:10`
  - AP / repeater → one node `A:mac` (bridges radio + wired port untagged)
  - link A–B joins nodes: access↔access joins the two access VLANs; trunk↔trunk joins every VLAN in both allowed
    lists' intersection plus native↔native (untagged); access↔trunk joins access VLAN with the trunk's native;
    router untagged ↔ switch access/native; router sub-interface vlan N ↔ switch trunk VLAN N (also when N is the
    trunk's native VLAN: tagged native frames are accepted). Every router sub-interface is its own L2 node, so an
    unconnected one is never in a shared "unknown" domain.
  - wireless host ↔ its AP node.
- Native VLAN mismatch on a trunk, or a sub-interface towards an access port → logged as a warning, behaves like
  real hardware (frames land in the wrong VLAN / are dropped).
- No STP: a loop between switches is detected (cycle in the switch graph) and **all ports of that loop go
  err-disabled** with a log line "loop detected" — keeps it simple and teaches not to make loops.

## 3. Layer 3

- IPv4, any prefix /8../30 (masks shown dotted). Hosts: DHCP or static (ip, prefix, gateway, dns).
- Router interfaces start **administratively down** (`shutdown`), like Cisco — need `no shutdown` / the GUI
  "Port status: On" switch. Interface needs an IP and an up link to be "up/up".
- Routing table per router: connected (interfaces up/up), static routes `ip route NET MASK NEXTHOP`, default route
  `0.0.0.0 0.0.0.0 NEXTHOP`. Longest prefix match. Next hop must be in a connected subnet.
- **Packet trace** `NetEngine.trace(src, dstIp, proto)` (used for everything): src host → (same subnet & same
  domain? ARP for dst) else ARP for gateway (must be a router interface/host with that IP in src's domain) → router:
  ACL in on ingress interface → route lookup → ACL out on egress → next hop ARP in egress domain → … TTL 16.
  Returns hops (device + interface + ip) and, on failure, a reason key (`unreachable.no_link`, `no_ip`,
  `no_gateway`, `arp_failed`, `no_route`, `acl_denied` (+ router/acl name), `ttl`, `host_down`, `service_off`).
- `reach(src, dst, proto)` = trace there **and** trace back (asymmetric routing breaks it, like real life).
- Address conflict: two hosts/interfaces with the same IP in one domain → both log "duplicate address", the
  later one (by MAC order) is disabled for traffic.
- ARP: every successful trace records ARP entries (ip → mac, game time) on the devices involved; entries expire after
  5 minutes. `arp -a` / `show arp` show them.
- ACLs (router): named or numbered lists of rules `permit|deny PROTO SRC/WILDCARD|any|host X DST... ` with
  implicit deny at the end; applied per interface `in`/`out`. Hit counters per rule. Only explicit traffic counts
  (ping, tracert, ssh/telnet, control, real item moves, DHCP); background checks (crafting summary, terminal
  storage list, scenario trigger polling, Desktop refreshes) run in `NetEngine.quietly(...)`: no hits, no deny log.
  `Proto` enum: ANY("ip"), ICMP, DHCP, DNS, STORAGE, CONTROL, TELEMETRY, MGMT.

## 4. Services

- **DHCP server** (`horonet:dhcp_server`): itself needs a static IP. Service on/off. Pools: name, network/prefix,
  default router, DNS server, start address, max users, lease time (minutes of game time, default 20 = one day).
  DORA: a DHCP host broadcasts in its domain; candidates = DHCP servers in the domain + relays (a router
  interface in the domain with `ip helper-address X` forwards to X via routing, `giaddr` = that interface IP).
  The server picks the pool whose network contains giaddr (or its own subnet for local requests), offers the first
  free address (skips addresses that answer ARP = conflict check, and existing leases). Leases stored in the server
  (mac → ip, expires, hostname). Clients renew at 50 % of lease time if the server is reachable; expired leases are
  freed; a host whose lease expires loses its address (169.254.x.x APIPA shown, no traffic).
- **DNS server** (`horonet:dns_server`): static IP, service on/off, A records `name → ip` (names
  `[a-z0-9-]{1,24}`, optionally with dots). Hosts resolve via their configured DNS server (DNS proto trace).
- **Router**: interfaces, sub-interfaces, static routes, ACLs, DHCP relay (`ip helper-address`), hostname,
  passwords (`enable secret`, `line vty` password), `show running-config` etc.
- **Switch**: VLANs, port modes, management SVI (`interface vlan 1` ip + `ip default-gateway`) so it can be
  managed over the network.

## 5. Hosts and what uses the network

| Device | Block id | Notes |
|---|---|---|
| PC | `horonet:pc` | Desktop UI: Command Prompt, IP Configuration, Wi-Fi, Event log, Network map. |
| Network Tablet | item `horonet:tablet` | Portable PC: wireless-only host stored per player (SavedData). Same Desktop UI. Needed for JEI/EMI network crafting pull. |
| Network Terminal | `horonet:terminal` | Shows storages it can reach with STORAGE. Auto-discovers storage interfaces in its own broadcast domain; more (routed) ones added by IP or DNS name in its config ("mapped storages"). |
| Storage interface | `horonet:storage_interface` | Directional (FACING towards the inventory, like a hopper). Exposes that block's `Capabilities.ItemHandler.BLOCK` as STORAGE and its fill level as TELEMETRY. **The only way an inventory joins a network.** |
| Scenario controller | `horonet:scenario_controller` | Rules WHEN→THEN using TELEMETRY from sensors and CONTROL to actuators/devices by IP or DNS name. |
| Sensors | see §6 | TELEMETRY hosts. |
| Actuators | see §6 | CONTROL hosts. |

Storage ownership: a storage interface has `shared` (default off). Crafting pull, scenario MOVE and terminals use
another player's storage interface only when it is shared (ownerless pre-0.14 interfaces count as shared);
unshared ones are not listed either.

Crafting pull (JEI/EMI "+"): sources = storage interfaces reachable (STORAGE, both ways) from the player's tablet
(tablet anywhere in the player's inventory, associated to Wi-Fi and with an IP). Without a tablet: explanation in the
action bar (`horonet.pull.why.no_tablet`, `…no_wifi`, `…no_ip`, `…no_storage`).

## 6. Sensors and actuators (all are hosts, wired or wireless)

Every sensor publishes `int value` (0..15 normalised, also shown raw) and `boolean active` each 10 ticks; it also
emits a comparator signal = value and a redstone output when active (configurable "redstone out" on/off).
- **Smoke detector** `smoke_sensor`: active when fire, soul fire, lit campfire, lava, or burning entity is in the
  column below it (up to 8 blocks down, ±2 horizontally). Value = number of sources (cap 15). Mount on ceilings.
- **Sound sensor** `sound_sensor`: listens to game events (vibrations) within 8 blocks; value = vibration
  frequency of the last event (like sculk, 1..15), active for 20 ticks after an event.
- **Motion sensor** `motion_sensor`: living entities moving (speed > 0.05) within radius 6 (config 2..12);
  value = count. Option "players only".
- **Rain sensor** `rain_sensor`: 0 clear, 8 rain/snow, 15 thunder (needs sky above).
- **Light sensor** `light_sensor`: block light level at its top face (0..15); option sky/daylight.
- **Water sensor** `water_sensor`: any adjacent water/flowing fluid → active.
- **Temperature sensor** `temperature_sensor`: biome temperature mapped to 0..15 + heat sources nearby.
- **Player detector** `player_sensor`: players within radius; optional list of names; value = count.
- **Redstone input** `redstone_sensor`: reads the redstone power it receives (0..15) and publishes it.
- Storage interface telemetry: fill level 0..15 and item counts by id (for scenario "items below/above").

Actuators:
- **Network relay** `relay`: redstone output 0..15 on all faces. CONTROL commands `on`, `off`, `toggle`,
  `pulse [ticks]`, `set N`. Pulse lengths 1..1200 ticks everywhere (CLI, GUI, CONTROL).
- **Block activator** `activator`: directional; CONTROL `use` = right-clicks the block in front with an empty
  hand (FakePlayer, owner's UUID for protection mods) — opens doors/trapdoors/gates, presses buttons/levers,
  rings bells, toggles lamps from other mods; `on`/`off`/`pulse` set OPEN/POWERED/LIT directly, but only for
  blocks in the tag `horonet:activator_toggleable` (doors, trapdoors, fence gates, redstone lamp); others answer
  `% BLOCK not supported, use "use"`.
- Any network device also accepts CONTROL `service on|off` (DHCP/DNS servers, AP radio, scenario controller) and
  `shutdown|no shutdown PORT` (router/switch) — "activate other blocks of the network" — but only from a host of
  the same owner (see commands-0.14.md §4); actuators and sensors only check reach / ACLs.

## 7. Configuration and UI

Single source of truth: device config lives in its block entity (`NetDeviceBlockEntity`), saved to NBT.
**Every change goes through a command line**: GUIs send IOS-like / Windows-like command lines with
`DeviceCommandPayload(pos, String line)`; the server runs them through the same interpreter as the CLI and replies
with `CliOutputPayload` and a fresh `DeviceSyncPayload(pos, CompoundTag)` (the config + status as NBT, read by the
client screens). So GUI and CLI can never disagree.

Access: right-click opens the device's config screen (tabs like real network gear: Physical, Config, specific tabs;
PC/tablet: Desktop). Allowed for the owner (placer), or anyone who entered the device's console password once
(remembered per player per device for the session). No password set → owner only. 3 wrong passwords → 30 s
lockout per player and device. Ownerless (pre-0.14) devices are claimed on first open or first command. Sneak +
right-click on a router / switch also lists every port with its face (`Gi0/0 (bottom) up, …`). Remote CLI: `ssh`/`telnet IP`
from a PC/tablet Command Prompt opens the remote device's CLI if MGMT is reachable and the vty password matches.

CLI (server side interpreter, one session per player per device; modes `>` user, `#` enable, `(config)#`,
`(config-if)#`, `(config-vlan)#`, `(dhcp-config)#`). Abbreviations (`conf t`, `int g0/0`, `sh ip int br`) and
`?` help. Supported:
- PC/tablet: `ipconfig [/all] [/release] [/renew]`, `ping IP|NAME [-n N]`, `tracert`, `nslookup NAME`, `arp -a`,
  `netsh wlan connect SSID KEY` / `netsh wlan show`, `ssh IP` / `telnet IP`, `hostname`, `help`, `cls`.
- Router: `enable`, `disable`, `configure terminal`, `hostname`, `interface X[.N]`, `ip address IP MASK`,
  `no ip address`, `shutdown`/`no shutdown`, `encapsulation dot1Q N`, `ip helper-address IP`,
  `ip access-group NAME in|out`, `ip route …`, `no ip route …`, `access-list N permit|deny …`,
  `ip access-list extended NAME` + rules, `enable secret`, `line vty 0 4` + `password`, `description`,
  `show running-config|ip interface brief|ip route|interfaces|access-lists|arp|vlan brief|mac address-table|log`,
  `ping`, `traceroute`, `exit`, `end`, `write memory` (no-op, prints [OK]), `do …`.
- Switch: `vlan N`, `name X`, `interface Fa0/N`, `switchport mode access|trunk`, `switchport access vlan N`,
  `switchport trunk native vlan N`, `switchport trunk allowed vlan LIST|all`, `shutdown`, `interface vlan N` +
  `ip address`, `ip default-gateway`, `show vlan brief`, `show interfaces trunk`, `show mac address-table`.
- Servers/AP/sensors/actuators: small command sets for their settings (`service dhcp on|off`, `ip dhcp pool`,
  `dns add NAME IP`, `wifi ssid X`, `wifi security wpa2 KEY`, `set radius N`, …).

## 8. Engine (`net/engine`)

`NetEngine.of(ServerLevel)` (one per level, dropped on server stop). Topology rebuilt when marked dirty (cable or
device placed/broken/recoloured, config changed, chunk with devices loaded/unloaded) and every 40 ticks (Wi-Fi /
tablets move; DHCP lease timers). Index of devices per level (`DeviceIndex`, like the old `NetIndex`). Tablets are
virtual hosts (`NetHost` interface: mac, hostConfig, position, hostname, kind, block-entity-or-null).
Engine owns per-host runtime state: link status, effective IP, ARP tables, per-port counters, logs.

### 8.1 Public engine API (implemented by F; server thread only)

All calls work on an up-to-date topology (a dirty engine rebuilds first). Types live in `net/engine`.

```java
NetEngine NetEngine.of(ServerLevel level)
static void NetEngine.markDirty(Level level)            // physical change: rescans cables (no-op on client / no engine)
void markDirty()
static void NetEngine.markConfigDirty(Level level)      // config-only change (configChanged()): rebuild, keep cable scan
void markConfigDirty()
<T> T quietly(Supplier<T> check)                         // background checks: no ACL hit counting / deny log
HostStatus status(NetHost host)                          // link, wireless, ip/prefix/gw/dns, source, usable, signal, ssid, apName, reason
TraceResult trace(NetHost src, int dstIp, Proto proto)  // one way: ok, reason key, detail, hops, target
TraceResult reach(NetHost src, int dstIp, Proto proto)  // there and back (reply skips the service check)
boolean reach(NetHost src, NetHost dst, Proto proto)
Resolution resolve(NetHost src, String nameOrIp)         // ip literal or A record via src's DNS server (DNS reach)
List<NetHost> discover(NetHost src, Proto proto, Set<Kind> kinds) // src's broadcast domain, reachable both ways
@Nullable NetHost findByIp(NetHost src, int ip)          // src's domain first, then anywhere in the level
List<RouteEntry> routerTable(NetHost router)             // code C / S / S*, net, prefix, via, iface
List<LinkInfo> links()                                   // every cable link with both port states and length
List<ArpEntry> arp(NetHost dev)                          // entries younger than 5 min
List<String[]> macTable(NetHost sw)                      // {vlan, mac, port}
List<PortState> ports(NetHost dev)
List<NetHost> wifiClients(NetHost radio)
int dhcpRenew(NetHost host)                              // ipconfig /renew -> address or 0
boolean dhcpRelease(NetHost host)                        // ipconfig /release
CompoundTag statusTag(NetHost host)                      // the "st" tag of docs/sync-0.14.md
```

Reason keys are constants of `TraceResult` (`horonet.net.unreachable.*`: no_link, no_ip, no_gateway,
arp_failed, no_route, acl_denied, ttl, host_down, service_off, duplicate, no_dns, name_not_found,
not_in_level); Wi-Fi failure keys are `horonet.wifi.*` (no_ssid, not_found, auth_failed, chain_too_long);
port states `PortState` → `horonet.port.<id>`.

Devices: `NetHost` (netKey, kind, mac, hostname, netPosition, hostConfig, log, device, serviceUp,
configChanged, dataChanged) is implemented by `NetDeviceBlockEntity` (all blocks) and `TabletHost`
(`TabletHost.find(player)` = null without a tablet item; `TabletHost.of(player)` always). Config sections are
public fields of the block entity (`host`, `router`, `sw`, `wifi`, `dhcp`, `dns`, `sensor`, `terminal`,
`actuator`, null when the kind has none). **After editing config call `configChanged()`** (saves + rebuild).

### 8.2 Refinements made by F (binding for C / G / S / R)

- `DeviceSyncPayload(BlockPos pos, int kind, boolean open, CompoundTag data)`: extra `open` flag — true on
  right-click (open the screen), false after a command (refresh only if open). `kind` = `Kind.ordinal()`.
  Tablet: `pos = BlockPos.ZERO`, kind TABLET.
- `DeviceCommandPayload(pos, tablet, line)`: line ≤ 256 chars, ≤ 20 lines / s / player; an empty line returns just
  the prompt. A player who may not configure a device that has a console password: the line is checked as the
  password (`Password OK` / `% Bad passwords`, prompt `Password:`), never passed to the CLI. Without a password
  only the owner (first player to open an ownerless device claims it).
- `CliOutputPayload(pos, tablet, prompt, lines)`: ≤ 512 lines × 256 chars, prompt ≤ 64 (truncated, never fails).
- Entry points: `net/cli/Cli.exec(ServerPlayer, NetHost, String) -> CliResult(prompt, lines)` and
  `Cli.close(player, device)` (C); `client/device/DeviceScreens.open/update/cliOutput` (G);
  `client/desktop/DesktopScreens.open/update/cliOutput` (C). CLI output goes to both client entry points.
- Hosts start **static with no address** (like real hosts); the tablet starts DHCP + wireless.
- Wi-Fi repeater: its `wifi` section (ssid / wpa2 / psk / channel / radio) is both the network it joins and the
  one it rebroadcasts (no separate uplink fields). Radio range drops 25 % with a same-channel radio < 8 blocks.
- Event log lines are English, IOS-syslog-like (`%LINK-3-UPDOWN: ...`), not translated.
- DHCP lease minutes: 1 minute = 1200 ticks (20 = one Minecraft day). A host that moves to another broadcast domain
  asks again at once (like reconnecting a cable); with no answer it keeps an unexpired lease.
- Hosts accept: ICMP / ANY / CONTROL all; DHCP / DNS only the servers with service on; STORAGE storage interface
  with an inventory in front; TELEMETRY sensors + storage interface; MGMT router, switch, servers, PC.
- Switch loops: every switch-to-switch link that lies on a cycle (incl. a cable from a switch to itself) is
  err-disabled while the loop exists (recovers automatically when it is broken).
- Missing / unknown ACL applied to an interface permits everything (IOS behaviour); locally generated router
  traffic skips outbound ACLs.
- BE type ids: `router` (router), `net_node` (switch, access point, repeater, DHCP, DNS, PC), `terminal`,
  `scenario_controller`, `storage_interface`, `sensor` (9 sensors), `actuator` (relay, activator).
  Device data is saved under NBT key `hn`; 0.13 data is ignored.
- Terminal layout (side / rank per storage) is saved in the terminal, keyed by inventory position. Anyone may use
  a terminal; its settings (button 1 in the terminal window) need configure rights.
- Scenario controller (interim, until S): right-click opens the old rules screen; storages are "last octet in the
  controller's own /24", must be storage interfaces reachable with STORAGE.
- Server config `network`: maxCableLength 100, wifiRange 24, rebuildInterval 40, maxDevicesPerLevel 1024,
  terminalMaxDevices 16, openRange 32.

## 9. Work packages (file ownership)

- **F – foundation** (sequential, first): delete `lan/`; `net/` model (Kind, Proto, Ip util, config classes, EventLog,
  NetDeviceBlockEntity, NetDeviceBlock, CableBlock, NetHost, TabletHost/TabletData), `net/engine/*` (topology, L2,
  Wi-Fi, L3 trace, DHCP/DNS/ARP, leases), `HoroRegistry` with **all** blocks/items/BEs listed here (stub classes for
  other packages), payloads + `Network.java` registration routing into stub entry points, migration of terminal /
  MenuTracker pull / scenario to compile against the new API (behaviour completed by S).
- **C – CLI + Desktop**: `net/cli/*` interpreters for all device kinds; PC block behaviour; tablet item;
  `client/desktop/*` Desktop screen (Command Prompt console with history, IP Configuration, Wi-Fi, log, map).
- **G – config GUIs**: `client/device/*` config screens for router, switch, AP, repeater,
  DHCP, DNS, host IP config (shared by all hosts), sending command lines.
- **S – sensors / actuators / storage / scenario / terminal**: `net/device/*` sensor, actuator, storage interface
  BEs; scenario controller rework (rules with sensor/actuator targets); terminal discovery + mapped storages;
  crafting pull via tablet.
- **R – resources**: textures (16×16, consistent style with existing `router_side.png` etc.), block models
  (cable multipart), blockstates, item models, recipes, loot tables, mineable tag, guide book chapters.
- Lang keys: each package writes its own fragments to `lang-src/<pkg>.en_us.json` and `lang-src/<pkg>.uk_ua.json`
  (repo root); the coordinator merges them into the real lang files.

## 10. Server cabinet (0.17)
- One block, 4 shelves for router / switch / DHCP server / DNS server. A shelf device behaves like the block device;
  it is addressed by (cabinet position, slot), key `b<pos>:<slot>`, and keeps its own MAC.
- Physical links of shelf devices are patch cords only (ports have no faces). A cord joins two ports, in the same
  cabinet or in two cabinets up to 8 blocks apart with the same owner.
- Uplink ports: one per cable colour entering the back face (at most 4). A patched uplink joins that colour strand.
- Each cord adds 1 block to the segment length; `maxCableLength` applies to cables and cords together.
- Removing a device or breaking the cabinet drops its cords; the configuration goes with the item. It stays on the
  server: the first placement or installation takes it, any other copy of the item is a fresh device.
- Taking a device out, patching and unplugging its ports need the cabinet owner who may also configure that device
  (its owner, or the console password entered). Breaking the cabinet is not protected, like breaking a device block.
- A loaded device whose MAC another loaded device already has (copied block data, pick-block) gets a new MAC.
