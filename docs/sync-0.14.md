# HoroNet 0.14 — device sync NBT (`DeviceSyncPayload.data`)

Produced by `NetDeviceBlockEntity.toSync(player)` (blocks) and `TabletHost.toSync()` (tablet); the `st` part by
`NetEngine.statusTag(host)`. Read-only for clients: every change goes back as a command line
(`docs/commands-0.14.md`). Addresses in `st` are dotted strings (`""` = none); addresses in `cfg` are packed
ints (`net.Ip.format(int)` to show them; 0 = none). Times are game ticks; `time` is the server game time when
the tag was built (use it with `expires` values).

## Top level (all kinds)

| key | type | meaning |
|---|---|---|
| `kind` | string | `Kind.id()`: router, switch, access_point, wifi_repeater, dhcp_server, dns_server, pc, tablet, terminal, storage_interface, scenario, smoke_sensor … redstone_sensor, relay, activator |
| `pos` | long | `BlockPos.asLong()` (0 for the tablet) |
| `hostname` | string | effective hostname |
| `mac` | string | Cisco format `0200.ab12.cd34` |
| `owner` | string | owner's name ("" = unclaimed) |
| `isOwner` | bool | the viewer is the owner |
| `time` | long | game time |
| `locked` | bool | viewer may not configure: **only the keys above are present**; show a password prompt and send the password as a command line |
| `cfg` | compound | config sections, see below (secrets stripped, except Wi-Fi keys) |
| `secrets` | compound | `console` bool (console password set); router/switch also `enable`, `vty` bools |
| `log` | list | `{t: long game time, m: string}` oldest first, ≤ 64 (`EventLog.clock(t)` → "HH:MM") |
| `power` | int | redstone output 0..15 |
| `st` | compound | live status, see below |
| `carried` | bool | tablet only: the player carries a tablet item |
| `sensor` / `actuator` / `storage` | compound | kind-specific live data, see the end |

## `cfg` sections (present only for kinds that have them)

`cfg.host` (all hosts incl. tablet): `dhcp` bool, `ip` int, `prefix` int (8..30), `gw` int, `dns` int,
`wireless` bool, `ssid` string, `psk` string, optional `lease` {`ip`,`prefix`,`gw`,`dns`,`server` int,
`obtained`,`expires` long}.

`cfg.router`: `ports` list of 6 iface tags (index = port Gi0/N); `subs` list of iface tags + `port` int,
`sub` int (name `Gi0/<port>.<sub>`); `routes` list {`net` int, `prefix` int, `via` int}; `acls` list
{`name` string, `extended` bool, `rules` list {`permit` bool, `proto` string keyword, `src`,`srcWild`,`dst`,
`dstWild` int (wildcard -1 = any, 0 = host), `hits` long}}.
Iface tag: `ip` int, `prefix` int, `shutdown` bool, `dot1q` int (subs), `desc` string, `aclIn` string,
`aclOut` string, `helpers` int[].

`cfg.switch`: `ports` list of 6 {`trunk` bool, `access` int, `native` int, `allowed` int[] (absent = all),
`shutdown` bool, `desc` string}; `vlans` list {`id` int, `name` string}; `sviVlan` int, `sviIp` int,
`sviPrefix` int, `sviShutdown` bool, `gw` int.

`cfg.wifi` (access point, repeater): `ssid` string, `wpa2` bool, `psk` string, `channel` int (1/6/11),
`radio` bool.

`cfg.dhcp`: `enabled` bool, `pools` list {`name` string, `net` int, `prefix` int, `router` int, `dns` int,
`start` int, `max` int, `lease` int minutes}, `leases` list {`mac` long, `ip` int, `expires` long, `host` string}.

`cfg.dns`: `enabled` bool, `records` list {`name` string, `ip` int}.

`cfg.sensor`: `radius` int, `playersOnly` bool, `redstoneOut` bool, `names` list of strings, `sky` bool.

`cfg.terminal`: `mapped` list of strings (IP or DNS name).

`cfg.actuator`: `level` int 0..15, `pulse` int ticks (1..1200).

## `st` (live status)

| key | type | meaning |
|---|---|---|
| `link` | bool | host: NIC connected (cable up / associated). router / switch: any port up. AP / repeater: wired up or radio on |
| `wireless` | bool | host uses Wlan0 |
| `ip`, `mask`, `gw`, `dns` | string | effective configuration (hosts: static, lease or APIPA; router: first up interface; switch: SVI) |
| `prefix` | int | |
| `src` | string | `static`, `dhcp`, `apipa`, `none` |
| `usable` | bool | the address carries traffic (false for APIPA / duplicate / none) |
| `reason` | string | lang key why not usable / not linked ("" = fine) |
| `ssid` | string | wireless host / radio: configured SSID |
| `signal` | float | 0..1 (0 = not associated) |
| `bars` | int | 0..4 |
| `ap` | string | hostname of the radio the host / repeater is associated with |
| `lease` | compound | hosts with a lease: `ip`, `server` string, `obtained`, `expires`, `left` long ticks |
| `ports` | list | per port: `i` int, `name` string (Gi0/0, Fa0/1, Eth0, Fa0/Wlan0), `state` string (`PortState.id()`: up, down, admin_down, unplugged, invalid, too_long, unloaded, err_disabled, in_use, not_used — lang `horonet.port.<state>`), `peer` hostname, `peerPort`, `len` int cable blocks, `face` string (direction name; hosts: the face in use or "") |
| `arp` | list | `ip`, `mac` string, `iface` string, `age` int seconds |
| `routes` | list | router: `code` (C / S / S*), `net`, `mask` string, `prefix` int, `via` string ("" connected), `iface` |
| `ifaces` | list | router: `name`, `ip`, `mask` string, `prefix` int, `status` ("up" / "down" / "administratively down"), `protocol` ("up"/"down"), `aclIn`, `aclOut` string, `vlan` int (dot1Q), `duplicate` bool |
| `macTable` | list | switch: `vlan` int, `mac` string, `port` string |
| `radio` | compound | AP / repeater: `on` bool, `range` float, `interference` bool, `depth` int (0 AP, 1..4 repeater, -1 off) |
| `clients` | list | AP / repeater: `name`, `mac`, `kind` string, `signal` float |

## Kind-specific live data (top level)

- Sensors: `sensor` {`value` int 0..15, `raw` int, `active` bool} (filled by package S).
- Relay / activator: `actuator` {`output` int 0..15}.
- Storage interface: `storage` {`present` bool, `shared` bool, `block` string id of the faced block, `slots` int,
  `fill` int 0..15}. `shared` is saved in the block entity's `hn.extra.shared`.
- Package S may add keys inside these compounds; it must not rename the existing ones.
- ME devices (0.15): `me` {`server` string target, `online` bool, `reason` / `detail` string (lang key + detail
  when offline), `controller` hostname}. Controller adds `public` bool, `allowed` list of names, `external` list
  {`target`, `priority` int, `ok` bool, `reason`, `detail`, `host`}, `bytesUsed` / `bytesTotal` / `items` long,
  `types` / `cells` / `drives` / `members` int. Drive adds `priority` int, `cells` list {`slot` int, `item` id,
  `used` / `total` long, `types` int} (`item` absent = empty slot). Bus adds `filter` list of 9 item ids ("" =
  empty), `blacklist` / `craft` / `export` / `inventory` bool, `speed` int, `last` string.
- ME-2 (autocrafting): controller adds `cpus` list (≤ 32) {`name` hostname, `bytes` long, `threads` int, `job`
  compound when busy} and `patterns` int (craftable keys with patterns). `job` = {`id` int, `item` name, `amount`
  long, `percent` int, `reason` / `detail` string (lang key `horonet.me.craft.why.*`, "" = running), `who` string,
  `bytes` long, `rows` list (≤ 12) {`item` name, `held` / `todo` / `active` long}}. Crafting CPU adds `bytes`,
  `threads`, `job`. Pattern provider adds `blocking` / `inventory` / `assembler` bool, `last` lang key
  (`horonet.me.provider.last.*`), `patterns` list of strings ("C|P count x name"). Assembler adds `busy` /
  `provider` bool, `making` name, `progress` int 0..100, `crafted` long.

## Cable block entity (0.17, `horonet:cable`)
Saved and sent as the update tag:
- `strands`: compound, colour name -> byte side mask (bit = `Direction.ordinal()`).
- `plugs`: compound, side name -> colour name (the strand plugged into the device on that side).
A cable without this data (pre-0.17) is one strand built from the block state (`color` + six side flags).

## Server cabinet (0.17, `horonet:cabinet`)
- `DeviceSyncPayload`, `DeviceCommandPayload`, `CliOutputPayload` carry `slot` after `pos` (-1 = the block itself).
  `DeviceClosePayload` stays position-only (one door per cabinet). Sync data of a shelf device adds `slot` int and
  reports port `face` as "".
- Update tag: `view` compound {`s0`..`s3` = device kind id}, `cords` list {`x`,`y`,`z` int offset to the partner,
  `port` int, `to` int, `id` long, `cabinet` UUID of the partner}. Port ids: shelf `slot * 8 + port`, uplink `32 + DyeColor id`. No configs or
  passwords are in the tag.
- Saved NBT: `uid` (random cabinet id), `owner`, `ownerName`, `shelves`, `cords`. A cord is valid only while the
  cabinet at its offset has that id and points back; otherwise the loaded end drops it.
- Item component `horonet:device` (router, switch, DHCP, DNS items): `id` UUID, `kind`, `hostname` only, because
  item components are synced to clients. The device's `hn` data (without the log, passwords included) is in the server
  saved data `horonet_devices` under `id` (`net/DeviceStore`); placing or installing the item takes the record out.

## Free wires (0.18, `horonet:wire_<colour>`)
Stored in the block entity of the device (standalone `NetDeviceBlockEntity`) or of the cabinet (shelf ports), saved and
sent in the update tag under `wires` (list). A device update tag always carries the marker byte `wv` so that removing the
last wire still produces a non-empty block entity packet. Shelf devices keep no wires of their own: the cabinet holds
them.
- Wire compound: `id` UUID, `owner` UUID (optional), `color` colour name, `paid` int (items charged, refunded
  exactly), `a` / `b` end compounds {`x`,`y`,`z` int, `cab` bool, `port` int, `face` int = `Direction.ordinal()` of the
  port face}, `pts` int array of x,y,z triples in 1/16 block (first = outside end `a`, last = outside end `b`).
- Both ends store the same record. On load a record is dropped (silently, no refund) unless it has an end at its own
  holder, the port exists, and a loaded partner holds an identical record; checked again every 40 ticks.
- Packets: S2C `WireDraft(points)` (flat x,y,z triples, at most 18 points, empty = no draft); C2S
  `WireRemove(uuid, segment)` (server finds the wire by `WireIndex`, checks reach and rights).

