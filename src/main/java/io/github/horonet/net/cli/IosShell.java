package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.Acl;
import io.github.horonet.net.config.Iface;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SwitchConfig;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.engine.PortState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import javax.annotation.Nullable;

/** IOS-like interpreter of routers and switches (modes, abbreviations, ?, do, show ...). */
final class IosShell extends Shell {
    enum Mode { USER, ENABLE, CONFIG, IF, SUBIF, SVI, VLAN, LINE, NACL }

    private static final Cmd R_USER = Cmd.root();
    private static final Cmd R_EXEC = Cmd.root();
    private static final Cmd R_CONF = Cmd.root();
    private static final Cmd R_IF = Cmd.root();
    private static final Cmd R_SUBIF = Cmd.root();
    private static final Cmd R_LINE = Cmd.root();
    private static final Cmd R_NACL = Cmd.root();
    private static final Cmd S_USER = Cmd.root();
    private static final Cmd S_EXEC = Cmd.root();
    private static final Cmd S_CONF = Cmd.root();
    private static final Cmd S_IF = Cmd.root();
    private static final Cmd S_SVI = Cmd.root();
    private static final Cmd S_VLAN = Cmd.root();
    private static final Cmd S_LINE = Cmd.root();

    static {
        exec(R_USER, false, true);
        exec(R_EXEC, true, true);
        exec(S_USER, false, false);
        exec(S_EXEC, true, false);
        conf(R_CONF, true);
        conf(S_CONF, false);
        routerIf(R_IF, false);
        routerIf(R_SUBIF, true);
        line(R_LINE);
        line(S_LINE);
        nacl(R_NACL);
        switchIf(S_IF);
        svi(S_SVI);
        vlanMode(S_VLAN);
    }

    private static IosShell ios(Ctx c) {
        return (IosShell) c.shell;
    }

    // ================================================================== trees

    private static void exec(Cmd t, boolean priv, boolean router) {
        if (!priv) {
            t.add("enable", (c, a) -> ios(c).enable(c));
        } else {
            t.add("enable", (c, a) -> { });
            t.add("disable", (c, a) -> ios(c).mode = Mode.USER);
            t.add("configure terminal", (c, a) -> {
                c.p("Enter configuration commands, one per line.  End with CNTL/Z.");
                ios(c).mode = Mode.CONFIG;
            });
            t.add("show running-config", (c, a) -> ios(c).running(c));
            t.add("show startup-config", (c, a) -> ios(c).running(c));
            t.add("write", IosShell::write);
            t.add("write memory", IosShell::write);
            t.add("copy running-config startup-config", IosShell::write);
            t.add("clear arp", (c, a) -> c.engine().clearArp(c.host));
            if (router) {
                t.add("clear access-list counters", IosShell::clearCounters);
            }
        }
        t.add("exit", (c, a) -> ios(c).logout(c));
        t.add("logout", (c, a) -> ios(c).logout(c));
        t.add("help", (c, a) -> help(c));
        t.add("ping TARGET", (c, a) -> Diag.pingIos(c, a.get(1), 5));
        t.add("ping TARGET repeat <1-10>", (c, a) -> Diag.pingIos(c, a.get(1), a.num(3)));
        t.add("traceroute TARGET", (c, a) -> Diag.traceIos(c, a.get(1)));
        t.add("show ip interface brief", (c, a) -> Show.ipIntBrief(c));
        t.add("show ip route", (c, a) -> Show.ipRoute(c));
        t.add("show interfaces", (c, a) -> Show.interfaces(c, null));
        t.add("show interfaces IFACE", (c, a) -> Show.interfaces(c, IfName.parse(a.get(2))));
        t.add("show arp", (c, a) -> Show.arp(c));
        t.add("show log", (c, a) -> Show.log(c));
        t.add("show logging", (c, a) -> Show.log(c));
        t.add("show version", (c, a) -> Show.version(c));
        if (router) {
            t.add("show access-lists", (c, a) -> Show.accessLists(c, ""));
            t.add("show access-lists ACL", (c, a) -> Show.accessLists(c, a.get(2)));
        } else {
            t.add("show vlan", (c, a) -> Show.vlanBrief(c));
            t.add("show vlan brief", (c, a) -> Show.vlanBrief(c));
            t.add("show interfaces trunk", (c, a) -> Show.trunks(c));
            t.add("show mac address-table", (c, a) -> Show.macTable(c));
        }
    }

    private static void common(Cmd t) {
        t.add("exit", (c, a) -> ios(c).exit(c));
        t.add("end", (c, a) -> ios(c).leaveConfig(c));
        t.add("do LINE#Exec_command", (c, a) -> { });
    }

    private static void conf(Cmd t, boolean router) {
        common(t);
        t.add("hostname HOSTNAME", (c, a) -> HostCommands.setHostname(c, a.get(1)));
        t.add("no hostname", (c, a) -> HostCommands.setHostname(c, ""));
        t.add("enable secret LINE#The_secret", (c, a) -> ios(c).secret(c, a.get(2)));
        t.add("enable password LINE#The_password", (c, a) -> ios(c).secret(c, a.get(2)));
        t.add("no enable secret", (c, a) -> ios(c).secret(c, ""));
        t.add("no enable password", (c, a) -> ios(c).secret(c, ""));
        t.add("line console <0-0>", (c, a) -> ios(c).enterLine(false));
        t.add("line vty <0-15>", (c, a) -> ios(c).enterLine(true));
        t.add("line vty <0-15> <0-15>", (c, a) -> ios(c).enterLine(true));
        t.add("interface IFACE", (c, a) -> ios(c).iface(c, a.get(1)));
        t.add("ip domain-lookup", (c, a) -> { });
        t.add("no ip domain-lookup", (c, a) -> { });
        t.add("service password-encryption", (c, a) -> { });
        t.add("no service password-encryption", (c, a) -> { });
        if (router) {
            t.add("no interface IFACE", (c, a) -> ios(c).noIface(c, a.get(2)));
            t.add("ip classless", (c, a) -> { });
            t.add("ip route A.B.C.D#Destination_prefix A.B.C.D#Destination_prefix_mask A.B.C.D#Forwarding_router's_address",
                    (c, a) -> ios(c).route(c, a.ip(2), a.ip(3), a.ip(4), false));
            t.add("no ip route A.B.C.D A.B.C.D A.B.C.D", (c, a) -> ios(c).route(c, a.ip(3), a.ip(4), a.ip(5), true));
            String rule = "LINE#SRC_[WILD]_(standard)_or_PROTO_SRC_DST_(extended);_any,_host_A.B.C.D,_A.B.C.D_WILDCARD";
            t.add("access-list <1-199>#IP_access_list_number permit " + rule, (c, a) -> ios(c).numberedAce(c, a));
            t.add("access-list <1-199> deny " + rule, (c, a) -> ios(c).numberedAce(c, a));
            t.add("access-list <1-199> remark LINE", (c, a) -> { });
            t.add("no access-list <1-199>", (c, a) -> ios(c).dropAcl(c, a.get(2)));
            t.add("ip access-list standard ACL", (c, a) -> ios(c).namedAcl(c, a.get(3), false));
            t.add("ip access-list extended ACL", (c, a) -> ios(c).namedAcl(c, a.get(3), true));
            t.add("no ip access-list standard ACL", (c, a) -> ios(c).dropAcl(c, a.get(4)));
            t.add("no ip access-list extended ACL", (c, a) -> ios(c).dropAcl(c, a.get(4)));
        } else {
            t.add("vlan <1-4094>#VLAN_ID", (c, a) -> ios(c).vlan(c, a.num(1)));
            t.add("no vlan <1-4094>", (c, a) -> ios(c).noVlan(c, a.num(2)));
            t.add("ip default-gateway A.B.C.D", (c, a) -> ios(c).swGateway(c, a.ip(2)));
            t.add("no ip default-gateway", (c, a) -> ios(c).swGateway(c, 0));
        }
    }

    private static void routerIf(Cmd t, boolean sub) {
        common(t);
        t.add("ip address A.B.C.D#IP_address A.B.C.D#IP_subnet_mask", (c, a) -> ios(c).rAddress(c, a.ip(2), a.ip(3)));
        t.add("no ip address", (c, a) -> ios(c).rAddress(c, 0, 0));
        t.add("shutdown", (c, a) -> ios(c).shutdown(c, true));
        t.add("no shutdown", (c, a) -> ios(c).shutdown(c, false));
        t.add("description LINE#Up_to_48_characters", (c, a) -> ios(c).description(c, a.get(1)));
        t.add("no description", (c, a) -> ios(c).description(c, ""));
        t.add("ip helper-address A.B.C.D#Destination_address", (c, a) -> ios(c).helper(c, a.ip(2), false));
        t.add("no ip helper-address", (c, a) -> ios(c).helper(c, 0, true));
        t.add("no ip helper-address A.B.C.D", (c, a) -> ios(c).helper(c, a.ip(3), true));
        t.add("ip access-group ACL in", (c, a) -> ios(c).accessGroup(c, a.get(2), true));
        t.add("ip access-group ACL out", (c, a) -> ios(c).accessGroup(c, a.get(2), false));
        t.add("no ip access-group in", (c, a) -> ios(c).accessGroup(c, "", true));
        t.add("no ip access-group out", (c, a) -> ios(c).accessGroup(c, "", false));
        t.add("no ip access-group ACL in", (c, a) -> ios(c).accessGroup(c, "", true));
        t.add("no ip access-group ACL out", (c, a) -> ios(c).accessGroup(c, "", false));
        t.add("duplex auto", (c, a) -> { });
        t.add("speed auto", (c, a) -> { });
        if (sub) {
            t.add("encapsulation dot1q <1-4094>#IEEE_802.1Q_VLAN_ID", (c, a) -> ios(c).dot1q(c, a.num(2)));
        }
    }

    private static void switchIf(Cmd t) {
        common(t);
        t.add("switchport mode access", (c, a) -> ios(c).swMode(c, false));
        t.add("switchport mode trunk", (c, a) -> ios(c).swMode(c, true));
        t.add("no switchport mode", (c, a) -> ios(c).swMode(c, false));
        t.add("switchport access vlan <1-4094>", (c, a) -> ios(c).accessVlan(c, a.num(3)));
        t.add("no switchport access vlan", (c, a) -> ios(c).accessVlan(c, 1));
        t.add("switchport trunk native vlan <1-4094>", (c, a) -> ios(c).nativeVlan(c, a.num(4)));
        t.add("no switchport trunk native vlan", (c, a) -> ios(c).nativeVlan(c, 1));
        t.add("switchport trunk allowed vlan VLANS", (c, a) -> ios(c).allowed(c, "set", a.get(4)));
        t.add("switchport trunk allowed vlan all", (c, a) -> ios(c).allowed(c, "all", ""));
        t.add("switchport trunk allowed vlan none", (c, a) -> ios(c).allowed(c, "none", ""));
        t.add("switchport trunk allowed vlan add VLANS", (c, a) -> ios(c).allowed(c, "add", a.get(5)));
        t.add("switchport trunk allowed vlan remove VLANS", (c, a) -> ios(c).allowed(c, "remove", a.get(5)));
        t.add("switchport trunk allowed vlan except VLANS", (c, a) -> ios(c).allowed(c, "except", a.get(5)));
        t.add("no switchport trunk allowed vlan", (c, a) -> ios(c).allowed(c, "all", ""));
        t.add("shutdown", (c, a) -> ios(c).shutdown(c, true));
        t.add("no shutdown", (c, a) -> ios(c).shutdown(c, false));
        t.add("description LINE#Up_to_48_characters", (c, a) -> ios(c).description(c, a.get(1)));
        t.add("no description", (c, a) -> ios(c).description(c, ""));
        t.add("duplex auto", (c, a) -> { });
        t.add("speed auto", (c, a) -> { });
    }

    private static void svi(Cmd t) {
        common(t);
        t.add("ip address A.B.C.D#IP_address A.B.C.D#IP_subnet_mask", (c, a) -> ios(c).sviAddress(c, a.ip(2), a.ip(3)));
        t.add("no ip address", (c, a) -> ios(c).sviAddress(c, 0, 0));
        t.add("shutdown", (c, a) -> ios(c).shutdown(c, true));
        t.add("no shutdown", (c, a) -> ios(c).shutdown(c, false));
    }

    private static void vlanMode(Cmd t) {
        common(t);
        t.add("name NAME#The_ascii_name_for_the_VLAN", (c, a) -> ios(c).vlanName(c, a.get(1)));
        t.add("no name", (c, a) -> ios(c).vlanName(c, ""));
    }

    private static void line(Cmd t) {
        common(t);
        t.add("password LINE#The_password", (c, a) -> ios(c).linePassword(c, a.get(1)));
        t.add("no password", (c, a) -> ios(c).linePassword(c, ""));
        t.add("login", (c, a) -> { });
        t.add("no login", (c, a) -> { });
        t.add("exec-timeout <0-35791>", (c, a) -> { });
        t.add("exec-timeout <0-35791> <0-59>", (c, a) -> { });
    }

    private static void nacl(Cmd t) {
        common(t);
        String rule = "LINE#SRC_[WILD]_(standard)_or_PROTO_SRC_DST_(extended)";
        t.add("permit " + rule, (c, a) -> ios(c).namedAce(c, a, 0));
        t.add("deny " + rule, (c, a) -> ios(c).namedAce(c, a, 0));
        t.add("<1-9999>#Sequence_number permit " + rule, (c, a) -> ios(c).namedAce(c, a, a.num(0)));
        t.add("<1-9999> deny " + rule, (c, a) -> ios(c).namedAce(c, a, a.num(0)));
        t.add("no <1-9999>", (c, a) -> ios(c).dropAce(c, a.num(1)));
        t.add("remark LINE", (c, a) -> { });
    }

    // ================================================================== state

    Mode mode = Mode.USER;
    private final boolean router;
    private int port;
    private int sub;
    private int vlan;
    private boolean vty;
    private String acl = "";
    private boolean changedConfig;

    IosShell(NetHost host, @Nullable String vtyFrom) {
        super(host, vtyFrom);
        this.router = host.kind().isRouter();
    }

    private NetDeviceBlockEntity be() {
        return host.device();
    }

    private RouterConfig rc() {
        return be().router;
    }

    private SwitchConfig sc() {
        return be().sw;
    }

    void privileged() {
        mode = Mode.ENABLE;
    }

    @Override
    String prompt() {
        String h = host.hostname();
        return switch (mode) {
            case USER -> h + ">";
            case ENABLE -> h + "#";
            case CONFIG -> h + "(config)#";
            case IF, SVI -> h + "(config-if)#";
            case SUBIF -> h + "(config-subif)#";
            case VLAN -> h + "(config-vlan)#";
            case LINE -> h + "(config-line)#";
            case NACL -> {
                Acl a = rc().acls.get(acl);
                yield h + (a != null && !a.extended ? "(config-std-nacl)#" : "(config-ext-nacl)#");
            }
        };
    }

    private Cmd tree(Mode m) {
        if (router) {
            return switch (m) {
                case USER -> R_USER;
                case ENABLE -> R_EXEC;
                case CONFIG -> R_CONF;
                case IF -> R_IF;
                case SUBIF -> R_SUBIF;
                case LINE -> R_LINE;
                case NACL -> R_NACL;
                default -> R_CONF;
            };
        }
        return switch (m) {
            case USER -> S_USER;
            case ENABLE -> S_EXEC;
            case CONFIG -> S_CONF;
            case IF -> S_IF;
            case SVI -> S_SVI;
            case VLAN -> S_VLAN;
            case LINE -> S_LINE;
            default -> S_CONF;
        };
    }

    private boolean inConfig() {
        return mode != Mode.USER && mode != Mode.ENABLE;
    }

    @Override
    void exec(Ctx c, String line) {
        if (be() == null) {
            c.p("% Device unavailable");
            return;
        }
        if (line.trim().startsWith("!")) {
            return; // comment
        }
        int plen = prompt().length();
        // "do <exec command>" from any config mode
        List<Cmd.Tok> toks = Cmd.tokenize(line);
        if (inConfig() && !toks.isEmpty() && toks.get(0).text().equalsIgnoreCase("do")) {
            int at = toks.size() > 1 ? toks.get(1).pos() : line.length();
            String rest = line.substring(at);
            run(c, tree(Mode.ENABLE), rest, plen + at);
            return;
        }
        if (line.endsWith("?")) {
            c.p(Cmd.help(tree(mode), line.substring(0, line.length() - 1), plen));
            return;
        }
        Cmd.Result r = Cmd.parse(tree(mode), line, plen, true);
        if (!r.ok() && r.firstWord && mode != Mode.CONFIG && inConfig()) {
            // IOS: a global command typed in a sub-mode leaves the sub-mode and runs
            Cmd.Result g = Cmd.parse(tree(Mode.CONFIG), line, plen, true);
            if (g.ok()) {
                mode = Mode.CONFIG;
                g.node.run.run(c, new Cmd.Args(g.words, g.restPos));
                return;
            }
        }
        if (!r.ok()) {
            if (r.firstWord && !inConfig() && toks.size() == 1 && !r.error.get(0).startsWith("% Ambiguous")) {
                c.p("Translating \"" + toks.get(0).text() + "\"...domain server (255.255.255.255)");
                c.p("% Unknown command or computer name, or unable to find computer address");
                return;
            }
            c.p(r.error);
            return;
        }
        r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
    }

    private void run(Ctx c, Cmd t, String line, int plen) {
        if (line.endsWith("?")) {
            c.p(Cmd.help(t, line.substring(0, line.length() - 1), plen));
            return;
        }
        Cmd.Result r = Cmd.parse(t, line, plen, true);
        if (!r.ok()) {
            c.p(r.error);
            return;
        }
        Mode keep = mode;
        r.node.run.run(c, new Cmd.Args(r.words, r.restPos));
        if (mode == Mode.USER || mode == Mode.ENABLE) {
            mode = keep; // "do exit" / "do disable" do not leave config mode
        }
    }

    private static void help(Ctx c) {
        c.p("Help may be requested at any point in a command by entering a question mark '?'.  If nothing matches,");
        c.p("the help list will be empty and you must backup until entering a '?' shows the available options.");
        c.p("Two styles of help are provided:");
        c.p("1. Full help is available when you are ready to enter a command argument (e.g. 'show ?') and describes");
        c.p("   each possible argument.");
        c.p("2. Partial help is provided when an abbreviated argument is entered and you want to know what arguments");
        c.p("   match the input (e.g. 'show pr?'.)");
    }

    // ================================================================== modes

    private void enable(Ctx c) {
        String secret = router ? rc().enableSecret : sc().enableSecret;
        if (secret.isEmpty()) {
            if (remote()) {
                c.p("% No password set");
                return;
            }
            mode = Mode.ENABLE;
            return;
        }
        pending = Pending.ENABLE;
        tries = 0;
    }

    @Override
    void password(Ctx c, String line) {
        if (pending != Pending.ENABLE) {
            super.password(c, line);
            return;
        }
        String secret = router ? rc().enableSecret : sc().enableSecret;
        if (!secret.isEmpty() && secret.equals(line)) {
            pending = Pending.NONE;
            tries = 0;
            mode = Mode.ENABLE;
            return;
        }
        if (++tries >= 3) {
            pending = Pending.NONE;
            tries = 0;
            c.p("% Bad secrets");
        }
    }

    private void logout(Ctx c) {
        if (remote()) {
            closed = true;
            return;
        }
        mode = Mode.USER;
        c.blank();
        c.p(host.hostname() + " con0 is now available");
        c.blank();
        c.p("Press RETURN to get started.");
    }

    private void exit(Ctx c) {
        if (mode == Mode.CONFIG) {
            leaveConfig(c);
        } else {
            mode = Mode.CONFIG;
        }
    }

    /** end / Ctrl-Z / exit from global config: back to privileged mode. */
    void leaveConfig(Ctx c) {
        if (!inConfig()) {
            return;
        }
        mode = Mode.ENABLE;
        c.blank();
        String line = "%SYS-5-CONFIG_I: Configured from " + c.origin();
        c.p(line);
        if (changedConfig) {
            c.log(line);
            changedConfig = false;
        }
    }

    private void changed(Ctx c) {
        changedConfig = true;
        c.changed();
    }

    private static void write(Ctx c, Cmd.Args a) {
        c.p("Building configuration...");
        c.p("[OK]");
    }

    private static void clearCounters(Ctx c, Cmd.Args a) {
        for (Acl acl : c.be().router.acls.values()) {
            for (Acl.Rule r : acl.rules) {
                r.hits = 0;
            }
        }
        c.host.dataChanged();
    }

    private void running(Ctx c) {
        List<String> lines = Show.runningConfig(be());
        int bytes = 0;
        for (String l : lines) {
            bytes += l.length() + 1;
        }
        c.p("Building configuration...");
        c.blank();
        c.p("Current configuration : " + bytes + " bytes");
        c.p(lines);
    }

    private void secret(Ctx c, String s) {
        if (s.length() > Text.MAX_PASSWORD) {
            c.p("% Secret too long (" + Text.MAX_PASSWORD + " characters at most)");
            return;
        }
        if (router) {
            rc().enableSecret = s;
        } else {
            sc().enableSecret = s;
        }
        changed(c);
    }

    private void enterLine(boolean vty) {
        this.vty = vty;
        mode = Mode.LINE;
    }

    private void linePassword(Ctx c, String pw) {
        if (pw.length() > Text.MAX_PASSWORD) {
            c.p("% Password too long (" + Text.MAX_PASSWORD + " characters at most)");
            return;
        }
        if (vty) {
            if (router) {
                rc().vtyPassword = pw;
            } else {
                sc().vtyPassword = pw;
            }
            changed(c);
        } else {
            be().setConsolePassword(pw);
            changedConfig = true;
            if (pw.isEmpty()) {
                c.p("% Console password removed: only the owner can open this device");
            }
        }
    }

    // ================================================================== interfaces

    private void iface(Ctx c, String text) {
        IfName n = IfName.parse(text);
        if (n == null) {
            c.p("% Invalid interface " + text);
            return;
        }
        if (router) {
            if (n.type() != IfName.GI || n.port() < 0 || n.port() >= RouterConfig.PORTS) {
                c.p("% Interface " + text + " does not exist (this router has GigabitEthernet0/0 to 0/5)");
                return;
            }
            port = n.port();
            sub = n.sub();
            if (sub == 0) {
                mode = Mode.IF;
                return;
            }
            boolean existed = rc().iface(port, sub) != null;
            if (rc().subOrCreate(port, sub) == null) {
                c.p("% Sub-interface limit reached (" + RouterConfig.MAX_SUBS + ")");
                return;
            }
            if (!existed) {
                changed(c);
                String l = "%LINK-5-CHANGED: Interface " + n.display() + ", changed state to "
                        + (rc().ports[port].shutdown ? "administratively down" : "up");
                c.p(l);
                c.log(l);
            }
            mode = Mode.SUBIF;
            return;
        }
        if (n.type() == IfName.FA && n.port() >= 1 && n.port() <= SwitchConfig.PORTS) {
            port = n.port() - 1;
            mode = Mode.IF;
            return;
        }
        if (n.type() == IfName.VLAN && n.port() >= 1 && n.port() <= 4094) {
            if (sc().sviVlan != n.port()) {
                c.p("% Note: one management interface only - moving it from Vlan" + sc().sviVlan + " to Vlan" + n.port());
                sc().sviVlan = n.port();
                changed(c);
            }
            vlan = n.port();
            mode = Mode.SVI;
            return;
        }
        c.p("% Interface " + text + " does not exist (this switch has FastEthernet0/1 to 0/6 and Vlan N)");
    }

    private void noIface(Ctx c, String text) {
        IfName n = IfName.parse(text);
        if (n == null || n.type() != IfName.GI) {
            c.p("% Invalid interface " + text);
            return;
        }
        if (n.sub() == 0) {
            c.p("% Physical interfaces cannot be deleted");
            return;
        }
        if (rc().subs.remove(RouterConfig.subKey(n.port(), n.sub())) == null) {
            c.p("% Interface " + n.display() + " does not exist");
            return;
        }
        changed(c);
        String l = "%LINK-5-CHANGED: Interface " + n.display() + ", changed state to deleted";
        c.p(l);
        c.log(l);
    }

    @Nullable
    private Iface cur() {
        return rc().iface(port, mode == Mode.SUBIF ? sub : 0);
    }

    private String curName() {
        if (router) {
            return IfName.longName(RouterConfig.ifaceName(port, mode == Mode.SUBIF ? sub : 0));
        }
        return mode == Mode.SVI ? "Vlan" + vlan : "FastEthernet0/" + (port + 1);
    }

    private void rAddress(Ctx c, int ip, int mask) {
        Iface f = cur();
        if (f == null) {
            c.p("% The interface no longer exists");
            mode = Mode.CONFIG;
            return;
        }
        if (ip == 0) {
            f.ip = 0;
            changed(c);
            return;
        }
        int prefix = Ip.prefixOf(mask);
        if (prefix < 8 || prefix > 30) {
            c.p("% Bad mask " + Ip.format(mask) + " for address " + Ip.format(ip));
            return;
        }
        if (!Ip.isHostAddress(ip, prefix)) {
            c.p("% Bad mask /" + prefix + " for address " + Ip.format(ip) + " (network or broadcast address)");
            return;
        }
        if (mode == Mode.SUBIF && f.dot1q == 0) {
            c.p("% Configuring IP routing on a LAN subinterface is only allowed if that");
            c.p("subinterface is already configured as part of an IEEE 802.1Q vLAN (encapsulation dot1Q N).");
            return;
        }
        String clash = overlap(ip, prefix, f);
        if (clash != null) {
            c.p("% " + Ip.format(Ip.network(ip, prefix)) + " overlaps with " + clash);
            return;
        }
        f.ip = ip;
        f.prefix = prefix;
        changed(c);
    }

    @Nullable
    private String overlap(int ip, int prefix, Iface self) {
        RouterConfig rc = rc();
        for (int p = 0; p < RouterConfig.PORTS; p++) {
            if (clashes(rc.ports[p], self, ip, prefix)) {
                return IfName.longName(RouterConfig.ifaceName(p, 0));
            }
        }
        for (var e : rc.subs.entrySet()) {
            if (clashes(e.getValue(), self, ip, prefix)) {
                return IfName.longName(RouterConfig.ifaceName(RouterConfig.portOf(e.getKey()), RouterConfig.subOf(e.getKey())));
            }
        }
        return null;
    }

    private static boolean clashes(Iface o, Iface self, int ip, int prefix) {
        if (o == self || o.ip == 0) {
            return false;
        }
        int p = Math.min(prefix, o.prefix);
        return Ip.network(ip, p) == Ip.network(o.ip, p);
    }

    private void shutdown(Ctx c, boolean shut) {
        boolean was;
        if (router) {
            Iface f = cur();
            if (f == null) {
                return;
            }
            was = f.shutdown;
            f.shutdown = shut;
        } else if (mode == Mode.SVI) {
            was = sc().sviShutdown;
            sc().sviShutdown = shut;
        } else {
            was = sc().ports[port].shutdown;
            sc().ports[port].shutdown = shut;
        }
        changed(c);
        if (was == shut) {
            return;
        }
        String name = curName();
        List<String> lines = new ArrayList<>();
        if (shut) {
            lines.add("%LINK-5-CHANGED: Interface " + name + ", changed state to administratively down");
            lines.add("%LINEPROTO-5-UPDOWN: Line protocol on Interface " + name + ", changed state to down");
        } else {
            boolean up;
            if (mode == Mode.SVI) {
                up = c.engine().status(host).link();
            } else {
                List<PortState> ps = c.engine().ports(host);
                up = port < ps.size() && ps.get(port) == PortState.UP;
            }
            lines.add("%LINK-5-CHANGED: Interface " + name + ", changed state to " + (up ? "up" : "down"));
            if (up) {
                lines.add("%LINEPROTO-5-UPDOWN: Line protocol on Interface " + name + ", changed state to up");
            }
        }
        c.blank();
        for (String l : lines) {
            c.p(l);
            c.log(l);
        }
        c.blank();
    }

    private void description(Ctx c, String d) {
        String text = Text.clean(d, Text.MAX_DESCRIPTION);
        if (router) {
            Iface f = cur();
            if (f != null) {
                f.description = text;
            }
        } else if (mode == Mode.IF) {
            sc().ports[port].description = text;
        }
        if (d.length() > Text.MAX_DESCRIPTION) {
            c.p("% Description cut to " + Text.MAX_DESCRIPTION + " characters");
        }
        changed(c);
    }

    private void dot1q(Ctx c, int v) {
        Iface f = cur();
        if (f == null) {
            return;
        }
        for (var e : rc().subs.entrySet()) {
            if (e.getValue() != f && RouterConfig.portOf(e.getKey()) == port && e.getValue().dot1q == v) {
                c.p("% Configuration of multiple subinterfaces of the same main interface with the same VID (" + v
                        + ") is not permitted.");
                return;
            }
        }
        f.dot1q = v;
        changed(c);
    }

    private void helper(Ctx c, int ip, boolean remove) {
        Iface f = cur();
        if (f == null) {
            return;
        }
        if (remove) {
            if (ip == 0) {
                f.helpers.clear();
            } else {
                f.helpers.remove(Integer.valueOf(ip));
            }
        } else {
            if (ip == 0) {
                c.p("% Invalid address");
                return;
            }
            if (!f.helpers.contains(ip)) {
                if (f.helpers.size() >= Iface.MAX_HELPERS) {
                    c.p("% Too many helper addresses (" + Iface.MAX_HELPERS + " at most)");
                    return;
                }
                f.helpers.add(ip);
            }
        }
        changed(c);
    }

    private void accessGroup(Ctx c, String name, boolean in) {
        Iface f = cur();
        if (f == null) {
            return;
        }
        if (in) {
            f.aclIn = name;
        } else {
            f.aclOut = name;
        }
        if (!name.isEmpty() && !rc().acls.containsKey(name)) {
            c.p("% Note: access list " + name + " is not defined yet (it permits everything until it is)");
        }
        changed(c);
    }

    // ================================================================== routes and ACLs

    private void route(Ctx c, int net, int mask, int via, boolean remove) {
        int prefix = Ip.prefixOf(mask);
        if (prefix < 0 || (net & ~Ip.mask(prefix)) != 0) {
            c.p("%Inconsistent address and mask");
            return;
        }
        if (via == 0) {
            c.p("%Invalid next hop address");
            return;
        }
        if (remove) {
            if (!rc().routes.remove(new RouterConfig.StaticRoute(net, prefix, via))) {
                c.p("%No matching route to delete");
                return;
            }
        } else if (!rc().addRoute(net, prefix, via)) {
            c.p("% Routing table full (" + RouterConfig.MAX_ROUTES + " static routes)");
            return;
        }
        changed(c);
    }

    private void numberedAce(Ctx c, Cmd.Args a) {
        int n = a.num(1);
        boolean ext = n >= 100;
        String name = String.valueOf(n);
        Acl acl = rc().acls.get(name);
        if (acl == null) {
            if (rc().acls.size() >= RouterConfig.MAX_ACLS) {
                c.p("% Too many access lists (" + RouterConfig.MAX_ACLS + ")");
                return;
            }
            acl = new Acl(name, ext);
        }
        Acl.Rule r = parseRule(c, a, ext);
        if (r == null) {
            return;
        }
        if (acl.rules.size() >= Acl.MAX_RULES) {
            c.p("% Access list " + name + " is full (" + Acl.MAX_RULES + " entries)");
            return;
        }
        acl.rules.add(r);
        rc().acls.putIfAbsent(name, acl);
        changed(c);
    }

    private void namedAcl(Ctx c, String name, boolean ext) {
        if (name.matches("[0-9]+")) {
            int n = Integer.parseInt(name);
            if (ext ? n < 100 || n > 199 : n < 1 || n > 99) {
                c.p("% Invalid access list number for a" + (ext ? "n extended" : " standard") + " list");
                return;
            }
        }
        Acl existing = rc().acls.get(name);
        if (existing != null && existing.extended != ext) {
            c.p("% A " + (existing.extended ? "extended" : "standard") + " access list named " + name + " already exists");
            return;
        }
        if (existing == null) {
            if (rc().acls.size() >= RouterConfig.MAX_ACLS) {
                c.p("% Too many access lists (" + RouterConfig.MAX_ACLS + ")");
                return;
            }
            rc().acls.put(name, new Acl(name, ext));
            changed(c);
        }
        this.acl = name;
        mode = Mode.NACL;
    }

    private void dropAcl(Ctx c, String name) {
        if (rc().acls.remove(name) == null) {
            c.p("% Access list " + name + " does not exist");
            return;
        }
        changed(c);
    }

    private void namedAce(Ctx c, Cmd.Args a, int seq) {
        Acl acl = rc().acls.get(this.acl);
        if (acl == null) {
            mode = Mode.CONFIG;
            return;
        }
        // shift words so parseRule sees ... permit|deny REST at indexes 2, 3
        List<String> w = new ArrayList<>();
        w.add("");
        if (seq == 0) {
            w.add("");
        }
        w.addAll(a.w);
        Acl.Rule r = parseRule(c, new Cmd.Args(w, a.restPos), acl.extended);
        if (r == null) {
            return;
        }
        if (acl.rules.size() >= Acl.MAX_RULES) {
            c.p("% Access list " + acl.name + " is full (" + Acl.MAX_RULES + " entries)");
            return;
        }
        int index = acl.rules.size();
        if (seq > 0) {
            index = Math.min(acl.rules.size(), Math.max(0, (seq - 1) / 10));
            if (seq % 10 == 0 && seq / 10 <= acl.rules.size()) {
                c.p("% Duplicate sequence number");
                return;
            }
        }
        acl.rules.add(index, r);
        changed(c);
    }

    private void dropAce(Ctx c, int seq) {
        Acl acl = rc().acls.get(this.acl);
        if (acl == null) {
            return;
        }
        int i = seq / 10 - 1;
        if (seq % 10 != 0 || i < 0 || i >= acl.rules.size()) {
            c.p("% Entry " + seq + " does not exist");
            return;
        }
        acl.rules.remove(i);
        changed(c);
    }

    /** Parses "permit|deny ..." at words 2 (action) and 3 (rest, from restPos). Prints errors; null on failure. */
    @Nullable
    private Acl.Rule parseRule(Ctx c, Cmd.Args a, boolean ext) {
        Acl.Rule r = new Acl.Rule();
        r.permit = a.get(2).equals("permit");
        String rest = a.get(3);
        int base = prompt().length() + Math.max(0, a.restPos);
        List<Cmd.Tok> t = Cmd.tokenize(rest);
        int i = 0;
        if (ext) {
            if (t.isEmpty()) {
                c.p("% Incomplete command.");
                return null;
            }
            Proto p = Proto.parse(t.get(0).text());
            if (p == null) {
                caret(c, base + t.get(0).pos());
                return null;
            }
            r.proto = p;
            i = 1;
        }
        int[] src = new int[2];
        i = addr(c, t, i, src, !ext, base);
        if (i < 0) {
            return null;
        }
        r.src = src[0];
        r.srcWild = src[1];
        if (ext) {
            int[] dst = new int[2];
            i = addr(c, t, i, dst, false, base);
            if (i < 0) {
                return null;
            }
            r.dst = dst[0];
            r.dstWild = dst[1];
        }
        if (i < t.size()) {
            caret(c, base + t.get(i).pos());
            return null;
        }
        return r;
    }

    private static void caret(Ctx c, int col) {
        c.p(" ".repeat(Math.max(0, col)) + "^");
        c.p("% Invalid input detected at '^' marker.");
    }

    /** any | host IP | IP [WILD] (wildcard optional when hostOk). Returns the next index or -1. */
    private static int addr(Ctx c, List<Cmd.Tok> t, int i, int[] out, boolean wildOptional, int base) {
        if (i >= t.size()) {
            c.p("% Incomplete command.");
            return -1;
        }
        String w = t.get(i).text().toLowerCase(Locale.ROOT);
        if (w.equals("any")) {
            out[0] = 0;
            out[1] = -1;
            return i + 1;
        }
        if (w.equals("host")) {
            if (i + 1 >= t.size()) {
                c.p("% Incomplete command.");
                return -1;
            }
            var ip = Ip.parse(t.get(i + 1).text());
            if (ip.isEmpty()) {
                caret(c, base + t.get(i + 1).pos());
                return -1;
            }
            out[0] = ip.getAsInt();
            out[1] = 0;
            return i + 2;
        }
        var ip = Ip.parse(w);
        if (ip.isEmpty()) {
            caret(c, base + t.get(i).pos());
            return -1;
        }
        var wild = i + 1 < t.size() ? Ip.parse(t.get(i + 1).text()) : java.util.OptionalInt.empty();
        if (wild.isEmpty()) {
            if (!wildOptional) {
                if (i + 1 >= t.size()) {
                    c.p("% Incomplete command.");
                } else {
                    caret(c, base + t.get(i + 1).pos());
                }
                return -1;
            }
            out[0] = ip.getAsInt();
            out[1] = 0;
            return i + 1;
        }
        out[1] = wild.getAsInt();
        out[0] = ip.getAsInt() & ~out[1];
        return i + 2;
    }

    // ================================================================== switch

    private void vlan(Ctx c, int id) {
        if (!sc().addVlan(id)) {
            c.p("% VLAN database full (" + SwitchConfig.MAX_VLANS + " VLANs)");
            return;
        }
        vlan = id;
        mode = Mode.VLAN;
        changed(c);
    }

    private void noVlan(Ctx c, int id) {
        if (id == 1) {
            c.p("%Default VLAN 1 may not be deleted.");
            return;
        }
        if (sc().vlans.remove(id) == null) {
            c.p("% VLAN " + id + " does not exist");
            return;
        }
        for (int i = 0; i < SwitchConfig.PORTS; i++) {
            if (!sc().ports[i].trunk && sc().ports[i].accessVlan == id) {
                c.p("% Fa0/" + (i + 1) + " is now inactive (its access VLAN was deleted)");
            }
        }
        changed(c);
    }

    private void vlanName(Ctx c, String name) {
        if (vlan == 1) {
            c.p("%Default VLAN 1 may not have its name changed.");
            return;
        }
        sc().vlans.put(vlan, name.isEmpty() ? SwitchConfig.defaultVlanName(vlan) : name);
        changed(c);
    }

    private void swGateway(Ctx c, int ip) {
        sc().defaultGateway = ip;
        changed(c);
    }

    private void swMode(Ctx c, boolean trunk) {
        sc().ports[port].trunk = trunk;
        changed(c);
    }

    private void accessVlan(Ctx c, int v) {
        SwitchConfig.Port p = sc().ports[port];
        p.accessVlan = v;
        if (!sc().vlans.containsKey(v)) {
            c.p("% Access VLAN does not exist. The port stays inactive until you create it (vlan " + v + ")");
        }
        if (p.trunk) {
            c.p("% Note: the port is in trunk mode; the access VLAN applies in access mode");
        }
        changed(c);
    }

    private void nativeVlan(Ctx c, int v) {
        sc().ports[port].nativeVlan = v;
        changed(c);
    }

    private void allowed(Ctx c, String op, String list) {
        SwitchConfig.Port p = sc().ports[port];
        TreeSet<Integer> given = new TreeSet<>();
        if (!list.isEmpty()) {
            for (String part : list.split(",")) {
                String[] r = part.split("-");
                int from = Integer.parseInt(r[0]);
                int to = r.length > 1 ? Integer.parseInt(r[1]) : from;
                if (from < 1 || to > 4094 || to < from) {
                    c.p("% Bad VLAN list " + list + " (1..4094)");
                    return;
                }
                if (to - from + given.size() > SwitchConfig.MAX_VLANS) {
                    c.p("% Too many VLANs in the list (" + SwitchConfig.MAX_VLANS + " at most) - use 'all' or 'except'");
                    return;
                }
                for (int v = from; v <= to; v++) {
                    given.add(v);
                }
            }
        }
        TreeSet<Integer> now = p.allowed == null ? null : new TreeSet<>(p.allowed);
        TreeSet<Integer> result;
        switch (op) {
            case "all" -> result = null;
            case "none" -> result = new TreeSet<>();
            case "set" -> result = given;
            case "add" -> {
                if (now == null) {
                    return;
                }
                result = now;
                result.addAll(given);
            }
            case "remove", "except" -> {
                result = op.equals("remove") && now != null ? now : new TreeSet<>(sc().vlans.keySet());
                result.removeAll(given);
                if (now == null || op.equals("except")) {
                    c.p("% Note: the list now holds the VLANs of this switch's database: " + Show.vlanList(new ArrayList<>(result)));
                }
            }
            default -> {
                return;
            }
        }
        if (result != null && result.size() > SwitchConfig.MAX_VLANS) {
            c.p("% Too many VLANs in the list (" + SwitchConfig.MAX_VLANS + " at most)");
            return;
        }
        p.allowed = result == null ? null : new ArrayList<>(result);
        changed(c);
    }

    private void sviAddress(Ctx c, int ip, int mask) {
        if (ip == 0) {
            sc().sviIp = 0;
            changed(c);
            return;
        }
        int prefix = Ip.prefixOf(mask);
        if (prefix < 8 || prefix > 30 || !Ip.isHostAddress(ip, prefix)) {
            c.p("% Bad mask " + Ip.format(mask) + " for address " + Ip.format(ip));
            return;
        }
        sc().sviIp = ip;
        sc().sviPrefix = prefix;
        changed(c);
    }
}
