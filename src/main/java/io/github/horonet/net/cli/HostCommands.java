package io.github.horonet.net.cli;

import io.github.horonet.net.Ip;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.TabletHost;
import io.github.horonet.net.config.HostConfig;
import io.github.horonet.net.config.Text;
import io.github.horonet.net.engine.HostStatus;

/**
 * The IP configuration lines every host understands (also emitted by the IP Configuration GUI), plus
 * {@code hostname} and the console {@code password}.
 */
final class HostCommands {
    private HostCommands() {}

    /** Adds the host IP configuration lines (only for devices with a NIC). */
    static void addIpConfig(Cmd t) {
        t.add("ip dhcp#Obtain_an_address_automatically_(DHCP)", HostCommands::dhcp);
        t.add("ip address A.B.C.D#IP_address A.B.C.D#Subnet_mask", HostCommands::address);
        t.add("no ip address", HostCommands::address);
        t.add("ip default-gateway A.B.C.D#Default_gateway", HostCommands::gateway);
        t.add("no ip default-gateway", HostCommands::gateway);
        t.add("ip dns-server A.B.C.D#DNS_server_address", HostCommands::dns);
        t.add("no ip dns-server", HostCommands::dns);
        t.add("wifi connect SSID", HostCommands::wifi);
        t.add("wifi connect SSID KEY", HostCommands::wifi);
        t.add("wired", HostCommands::wired);
    }

    /** hostname / password lines shared by every non-IOS device. */
    static void addIdentity(Cmd t) {
        t.add("hostname", (c, a) -> c.p(c.host.hostname()));
        t.add("hostname HOSTNAME", HostCommands::hostname);
        t.add("no hostname", HostCommands::hostname);
        t.add("password LINE#Console_password", HostCommands::password);
        t.add("no password", HostCommands::password);
    }

    static HostConfig hc(Ctx c) {
        return c.host.hostConfig();
    }

    static void dhcp(Ctx c, Cmd.Args a) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return;
        }
        hc.dhcp = true;
        c.changed();
        c.log("%SYS-5-CONFIG_I: IP configuration set to DHCP from " + c.origin());
        int ip = c.engine().dhcpRenew(c.host);
        HostStatus st = c.engine().status(c.host);
        if (ip != 0) {
            c.p("DHCP request successful: " + Ip.cidr(ip, st.prefix() == 0 ? 24 : st.prefix())
                    + (st.gateway() != 0 ? ", gateway " + Ip.format(st.gateway()) : "")
                    + (st.dns() != 0 ? ", DNS " + Ip.format(st.dns()) : ""));
        } else {
            c.p("DHCP request failed: no DHCP server answered."
                    + (Ip.isApipa(st.ip()) ? " Using " + Ip.format(st.ip()) + " (APIPA)." : ""));
            if (!st.link()) {
                c.p("% " + Fmt.reason(st.reason(), ""));
            }
        }
    }

    static void address(Ctx c, Cmd.Args a) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return;
        }
        if (a.neg()) {
            hc.dhcp = false;
            hc.ip = 0;
            hc.clearLease();
            c.changed();
            c.log("%SYS-5-CONFIG_I: IP address removed from " + c.origin());
            return;
        }
        int ip = a.ip(2);
        int prefix = Ip.prefixOf(a.ip(3));
        if (prefix < 8 || prefix > 30) {
            c.p("% Bad mask " + a.get(3) + " (use a contiguous mask from 255.0.0.0 to 255.255.255.252)");
            return;
        }
        if (!Ip.isHostAddress(ip, prefix)) {
            c.p("% " + a.get(2) + " is not a host address in " + Ip.cidr(Ip.network(ip, prefix), prefix)
                    + " (network or broadcast address)");
            return;
        }
        if (Ip.isApipa(ip)) {
            c.p("% 169.254.x.x addresses are reserved for automatic configuration");
            return;
        }
        hc.dhcp = false;
        hc.ip = ip;
        hc.prefix = prefix;
        hc.clearLease();
        if (hc.gateway != 0 && !Ip.inSubnet(hc.gateway, ip, prefix)) {
            c.p("% Warning: the default gateway " + Ip.format(hc.gateway) + " is not in " + Ip.cidr(Ip.network(ip, prefix), prefix));
        }
        c.changed();
        c.log("%SYS-5-CONFIG_I: IP address set to " + Ip.cidr(ip, prefix) + " from " + c.origin());
    }

    static void gateway(Ctx c, Cmd.Args a) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return;
        }
        if (a.neg()) {
            hc.gateway = 0;
        } else {
            int gw = a.ip(2);
            if (gw == 0 || Ip.isApipa(gw)) {
                c.p("% Invalid gateway address");
                return;
            }
            if (hc.ip != 0 && !Ip.inSubnet(gw, hc.ip, hc.prefix)) {
                c.p("% Warning: " + a.get(2) + " is not in the host's subnet " + Ip.cidr(Ip.network(hc.ip, hc.prefix), hc.prefix));
            }
            hc.gateway = gw;
        }
        if (hc.dhcp) {
            c.p("% Note: DHCP is on - the gateway from the DHCP server is used until you set a static address");
        }
        c.changed();
    }

    static void dns(Ctx c, Cmd.Args a) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return;
        }
        if (a.neg()) {
            hc.dns = 0;
        } else {
            int ip = a.ip(2);
            if (ip == 0) {
                c.p("% Invalid DNS server address");
                return;
            }
            hc.dns = ip;
        }
        if (hc.dhcp) {
            c.p("% Note: DHCP is on - the DNS server from the DHCP server is used until you set a static address");
        }
        c.changed();
    }

    static void wifi(Ctx c, Cmd.Args a) {
        connect(c, a.get(2), a.get(3));
    }

    /** Joins a Wi-Fi network (also netsh wlan connect). Returns false on invalid input. */
    static boolean connect(Ctx c, String ssid, String key) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return false;
        }
        if (!Text.validSsid(ssid)) {
            c.p("% Invalid SSID (1..32 characters)");
            return false;
        }
        if (!key.isEmpty() && !Text.validPsk(key)) {
            c.p("% Invalid key (WPA2 keys have 8..63 characters)");
            return false;
        }
        hc.wireless = true;
        hc.ssid = ssid;
        hc.psk = key;
        c.changed();
        return true;
    }

    static void wired(Ctx c, Cmd.Args a) {
        HostConfig hc = hc(c);
        if (hc == null) {
            c.p("% This device has no host NIC");
            return;
        }
        if (c.host instanceof TabletHost || c.host.kind() == Kind.TABLET) {
            c.p("% The tablet has no wired NIC");
            return;
        }
        hc.wireless = false;
        c.changed();
        c.p("Using the wired NIC FastEthernet0.");
    }

    static void hostname(Ctx c, Cmd.Args a) {
        String name = a.neg() ? "" : a.get(1);
        setHostname(c, name);
    }

    static boolean setHostname(Ctx c, String name) {
        NetHost h = c.host;
        boolean ok;
        if (h instanceof TabletHost t) {
            ok = t.setHostname(name);
        } else if (h.device() != null) {
            ok = h.device().setHostname(name);
        } else {
            ok = false;
        }
        if (!ok) {
            c.p("% Invalid hostname (letters, digits and '-', 1..24 characters)");
        }
        return ok;
    }

    static void password(Ctx c, Cmd.Args a) {
        NetDeviceBlockEntity be = c.be();
        if (be == null) {
            c.p("% The tablet has no console password (it is yours alone)");
            return;
        }
        if (!be.isOwner(c.player) && be.owner() != null && c.shell.vtyFrom == null && !be.canConfigure(c.player)) {
            c.p("% Only the owner can change the password");
            return;
        }
        if (a.neg()) {
            be.setConsolePassword("");
            c.p("Console password removed: only the owner can open this device.");
        } else {
            String pw = a.get(1);
            if (pw.length() > Text.MAX_PASSWORD) {
                c.p("% Password too long (" + Text.MAX_PASSWORD + " characters at most)");
                return;
            }
            be.setConsolePassword(pw);
            c.p("Console password set.");
        }
        c.log("%SYS-5-CONFIG_I: console password changed from " + c.origin());
    }
}
