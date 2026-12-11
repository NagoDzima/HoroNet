# HoroNet 0.14 — canonical command reference

The single source of truth for the CLI (package C implements it in `net/cli`) and for the GUIs (package G emits
exactly these lines through `DeviceCommandPayload`). Every config change goes through one of these lines.

Conventions: `IP` dotted quad; `MASK` dotted netmask (contiguous, /8../30 for interfaces; any for routes);
`WILD` wildcard mask; `N` decimal; `NAME` `[A-Za-z0-9_-]{1,24}`; `HOST` hostname `[A-Za-z0-9][A-Za-z0-9-]{0,23}`;
`DNSNAME` `[a-z0-9-]{1,24}(.[a-z0-9-]{1,24}){0,3}`; `PORT` interface name. `[x]` optional, `a|b` choice.
Keywords are case-insensitive and may be abbreviated to any unique prefix (`conf t`, `int g0/0`,
`sh ip int br`, `no shut`). Interface names accept `GigabitEthernet0/1`, `Gi0/1`, `g0/1`; `FastEthernet0/1`,
`Fa0/1`, `f0/1`; `Vlan1`, `vlan 1`. `?` at the end of a line lists what may follow (help, no change). `no …`
negates a config command where it makes sense. `do <exec command>` runs an exec command from any config mode.
An empty line returns only the prompt. Errors: `% Invalid input detected at '^' marker.`,
`% Incomplete command.`, `% Ambiguous command: "x"`, `% Unknown command` (first line of the output).

## 0. Access (handled by F before the CLI)

If the player may not configure the device and it has a console password, every line is taken as the password:
answer `Password OK` (unlocked for the session) or `% Bad passwords` with prompt `Password:`. Three wrong
passwords (per player and device) lock it for 30 s (`% Bad passwords - locked for 30 s`, then
`% Too many bad passwords - locked for N s`; logged as `%SEC-4-LOGIN_FAILED`). `::` batch lines sent to a locked
device (Desktop auto-refresh) are answered `% Device is locked` and never count as attempts. A device without an
owner (placed before 0.14) is claimed by the first player who opens it or sends it a command.

Batches (`::a; b; c`, used by GUIs): split at `;` outside `"double quotes"`; inside quotes `\"` and `\\` escape a
quote / backslash (the same quoting as every command word). Each part runs in a fresh scratch session. Routers /
switches start it in privileged mode for the owner; when an `enable secret` is set, other players start in user
mode and have to send `enable` and the secret like on the console. Batches ending in `/raw` (Desktop refreshes)
are background checks: they do not count ACL hits.

## 1. Router and switch (IOS-like)

Modes and prompts (`H` = hostname): user `H>`, privileged `H#`, global `H(config)#`, interface
`H(config-if)#`, sub-interface `H(config-subif)#`, VLAN `H(config-vlan)#`, line `H(config-line)#`,
named ACL `H(config-ext-nacl)#` / `H(config-std-nacl)#`, DHCP pool (DHCP server only) `H(dhcp-config)#`.

### Exec (`>` and `#`)
| command | mode | effect |
|---|---|---|
| `enable` | > | to `#` (asks `Password:` if `enable secret` is set; next line is the secret) |
| `disable` | # | back to `>` |
| `exit` / `logout` | > # | close the session (GUI console clears) |
| `configure terminal` | # | to `(config)#` |
| `ping IP\|NAME [repeat N]` | > # | 1..10 (default 5) traces with ICMP both ways; `!!!!!` / `.....`, success rate, reason of failure |
| `traceroute IP\|NAME` | > # | hop list, `*` and reason at failure |
| `show running-config` | # | full config in IOS syntax (the lines below) |
| `show ip interface brief` | > # | Interface / IP-Address / OK? / Method / Status / Protocol |
| `show interfaces [PORT]` | > # | per port: status, protocol, MAC, IP, description, cable peer, port state reason |
| `show ip route` | > # | codes `C`, `S`, `S*`, `Gateway of last resort is …` |
| `show access-lists [NAME]` | > # | rules with `(N matches)` |
| `show arp` | > # | Protocol / Address / Age (min) / Hardware Addr / Interface |
| `show vlan brief` | > # | switch: VLAN / Name / Status / Ports |
| `show interfaces trunk` | > # | switch: trunk ports, native VLAN, allowed VLANs |
| `show mac address-table` | > # | switch: Vlan / Mac Address / Type DYNAMIC / Ports |
| `show log` / `show logging` | > # | event log |
| `show version` | > # | model line, uptime, MAC |
| `write memory` / `copy running-config startup-config` | # | no-op, prints `[OK]` (config is always saved) |
| `clear arp` / `clear access-list counters` | # | resets ARP table / hit counters |

### Global config (`(config)#`)
| command | device | effect |
|---|---|---|
| `hostname HOST` | both | rename (`no hostname` = default) |
| `enable secret PASSWORD` / `no enable secret` | both | privileged-mode password |
| `line console 0` → `password PASSWORD` / `no password` | both | console password = who may open the device (see §0) |
| `line vty 0 4` → `password PASSWORD` / `no password` | both | password for `ssh` / `telnet` from a PC (MGMT) |
| `interface PORT` | both | to `(config-if)#`; router `Gi0/0`..`Gi0/5`, switch `Fa0/1`..`Fa0/6`, switch `Vlan N` |
| `interface Gi0/N.S` | router | creates sub-interface S (1..9999) → `(config-subif)#` |
| `no interface Gi0/N.S` | router | deletes a sub-interface |
| `ip route NET MASK NEXTHOP` / `no ip route NET MASK NEXTHOP` | router | static route; `0.0.0.0 0.0.0.0 NEXTHOP` = default |
| `access-list N permit\|deny SRC [WILD]` | router | standard list 1..99; SRC = `any`, `host IP` or `IP WILD` |
| `access-list N permit\|deny PROTO SRC DST` | router | extended list 100..199; PROTO = `ip icmp dhcp dns storage control telemetry mgmt`; SRC/DST = `any`, `host IP`, `IP WILD` |
| `no access-list N` | router | deletes the list |
| `ip access-list standard\|extended NAME` | router | named list → rules without the `access-list N` prefix: `[SEQ] permit\|deny …`, `no SEQ` |
| `vlan N` / `no vlan N` | switch | create / delete VLAN 2..4094 → `(config-vlan)#` `name NAME` |
| `ip default-gateway IP` / `no ip default-gateway` | switch | gateway of the management SVI |

### Interface config (`(config-if)#`, `(config-subif)#`)
| command | device | effect |
|---|---|---|
| `ip address IP MASK` / `no ip address` | router, switch SVI | address (router ports and sub-interfaces; switch only on `interface vlan N`) |
| `shutdown` / `no shutdown` | both | admin state (router ports start shut down, switch SVI too) |
| `description TEXT` / `no description` | both | ≤ 48 chars |
| `encapsulation dot1Q N` | router subif | VLAN tag of the sub-interface |
| `ip helper-address IP` / `no ip helper-address [IP]` | router | DHCP relay target (≤ 4) |
| `ip access-group NAME\|N in\|out` / `no ip access-group in\|out` | router | apply ACL |
| `switchport mode access\|trunk` | switch | port mode |
| `switchport access vlan N` | switch | access VLAN (must exist in `show vlan`, else the port is inactive) |
| `switchport trunk native vlan N` | switch | native VLAN |
| `switchport trunk allowed vlan LIST\|all\|add LIST\|remove LIST` | switch | LIST = `10,20,30-35` |
| `exit` | all config modes | one level up; `end` / Ctrl-Z → `#` |

## 2. PC and tablet (Windows-like Command Prompt, prompt `C:\>`)

| command | effect |
|---|---|
| `ipconfig` / `ipconfig /all` | address, mask, gateway (`/all`: MAC, DHCP enabled, DHCP server, lease, DNS, Wi-Fi SSID / signal) |
| `ipconfig /release` / `ipconfig /renew` | DHCP release / DORA now (`NetEngine.dhcpRelease / dhcpRenew`) |
| `ping IP\|NAME [-n N]` | N (1..10, default 4) ICMP reaches: `Reply from …`, `Request timed out.`, `Destination host unreachable.`, statistics |
| `tracert IP\|NAME` | hops |
| `nslookup NAME` | `Server:` / `Address:` / `Name:` lines or `*** … can't find NAME: Non-existent domain` |
| `arp -a` | ARP cache |
| `netsh wlan show` | SSID, signal bars, state, AP name; networks in range |
| `netsh wlan connect SSID [KEY]` | set Wi-Fi network and key, enables wireless |
| `netsh wlan disconnect` | clear SSID |
| `ssh IP\|NAME` / `telnet IP\|NAME` | remote CLI of a router / switch / server: MGMT reach, then `Password:` (vty password); `exit` returns |
| `hostname` | prints hostname; `hostname HOST` renames |
| `cls` | clear screen (client side) |
| `help` | command list |
| **IP configuration (shared by every host, also emitted by the IP Configuration GUI):** | |
| `ip dhcp` | use DHCP (asks at once) |
| `ip address IP MASK` | static address (switches to static) |
| `no ip address` | static, no address |
| `ip default-gateway IP` / `no ip default-gateway` | static gateway |
| `ip dns-server IP` / `no ip dns-server` | static DNS server |
| `wifi connect SSID [KEY]` | wireless NIC on that network (same as `netsh wlan connect`) |
| `wired` | back to the wired NIC (not on the tablet) |
| `password PASSWORD` / `no password` | console password of this device (owner / unlocked only) |

## 3. Small command sets (other devices, prompt `H#`, no modes)

Every one of these devices also understands: the **IP configuration** lines of §2 (hosts only), `hostname HOST`,
`password PASSWORD` / `no password`, `ping`, `show ip` (effective config), `show log`, `help`.

| device | commands |
|---|---|
| Access point / Wi-Fi repeater | `wifi ssid SSID`, `wifi security open`, `wifi security wpa2 KEY` (8..63 chars), `wifi channel 1\|6\|11`, `service radio on\|off`, `show wifi` (radio, range, interference, clients; repeater: uplink AP, signal, depth) |
| DHCP server | `service dhcp on\|off`, `ip dhcp pool NAME` → `(dhcp-config)#`: `network IP MASK` (without it the network is derived from `start` / `default-router` and the mask, else `% Pool has no network`; `show ip dhcp pool` warns about such pools), `default-router IP`, `dns-server IP`, `start IP`, `max-users N` (1..1024), `lease N` (minutes 1..1440), `exit`; `no ip dhcp pool NAME`; `show ip dhcp binding` (leases), `show ip dhcp pool`, `clear ip dhcp binding *\|IP` |
| DNS server | `service dns on\|off`, `dns add DNSNAME IP`, `dns remove DNSNAME`, `show dns` (records) |
| Sensors | `set radius N` (2..12), `set players-only on\|off` (motion), `set redstone on\|off`, `set sky on\|off` (light), `player add NAME`, `player remove NAME` (player detector), `show sensor` (value, raw, active) |
| Relay | `on`, `off`, `toggle`, `pulse [TICKS]`, `set N` (0..15), `set pulse TICKS` (default length); TICKS 1..1200 |
| Block activator | `use`, `on`, `off`, `pulse [TICKS]`, `set pulse TICKS` (TICKS 1..1200); `on` / `off` / `pulse` only for blocks in the tag `horonet:activator_toggleable` (doors, trapdoors, fence gates, redstone lamp), others answer `% BLOCK not supported, use "use"` |
| Storage interface | `show storage` (block, slots, fill, shared), `shared on\|off` (default off: only devices / tablets of the same owner may take items from it or list it; on: anyone the network lets through) |
| Network terminal | `storage add IP\|DNSNAME`, `storage remove IP\|DNSNAME`, `show storage` (local + mapped, reachable or reason) |
| Scenario controller | `service scenario on\|off`, `show scenario` (rules are edited in its own screen) |

### ME storage (0.15, registered through `net/cli/CliExtensions`)

| device | commands |
|---|---|
| Every ME device but the controller | `me server IP\|DNSNAME` (which controller to join), `no me server`, `show me` (server, online / reason; drive: priority + cells; bus: direction, mode, speed, filter, last operation) |
| ME controller | `show me status` (devices, cells, bytes, types, items, access, external storages), `show me` (same), `show me items [WORD]` (top 40 by count, WORD filters by id / name), `me storage add IP\|DNSNAME [priority 0-100]` (a storage interface; adds or re-prioritises), `me storage remove IP\|DNSNAME`, `me public on\|off`, `me allow PLAYER`, `me deny PLAYER` (max 16) |
| ME drive | `priority N` (0..100; higher fills first, ties: sources already holding the item first) |
| ME import / export bus | `filter add ITEM` (id, `minecraft:` optional), `filter remove ITEM`, `filter clear`, `mode whitelist\|blacklist`, `speed N` (1..64 items per operation; interval = server config `me.busInterval`), export only: `craft on\|off` (ask autocrafting when storage runs out) |

| ME controller (autocrafting, ME-2) | `show me jobs` (CPUs, running jobs with state and per-item have / to make / in progress), `show me patterns` (≤ 40 patterns: type, makes, from), `me craft ITEM N` (1..1000000; plans now, prints missing items or starts on the smallest free CPU), `me cancel JOB` (job owner or who may configure the controller / CPU) |
| ME crafting CPU | `cancel` (cancel its job: items go back to storage) |
| ME pattern provider | `blocking on\|off` |

PC / tablet Command Prompt (§2): `me server IP|NAME` (saved per PC / tablet), `no me server`, `me show` (target and
whether it is reachable), `me terminal` (opens the storage list; local console only, explicit ME traffic counted on
ACLs). The Desktop app "Storage" uses these lines.
Autocrafting from a PC / tablet (ME-2, through the same `me server`): `me craft ITEM N`, `me cancel JOB`, `me jobs`,
`me patterns`.

## 4. CONTROL commands over the network

Sent by the scenario controller (and by `control IP\|NAME COMMAND` from a PC / tablet Command Prompt) as
CONTROL traffic (reach both ways, ACLs apply). The target runs the same line through its own command set,
limited to: relay / activator lines of §3, `service dhcp|dns|radio|scenario on|off`, and on routers / switches
`shutdown PORT` / `no shutdown PORT`.

Ownership: relays, activators and sensors obey anyone the network (reach + ACLs) lets through. Every other kind
(router, switch, access point, repeater, DHCP / DNS server, scenario controller, PC, terminal, storage interface)
accepts CONTROL only when the sending host has the same owner (a tablet's owner is its player); otherwise
`% Access denied: H belongs to OWNER (CONTROL of infrastructure needs the same owner)`.
