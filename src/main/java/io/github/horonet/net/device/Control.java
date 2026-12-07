package io.github.horonet.net.device;

import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.NetHost;
import io.github.horonet.net.Proto;
import io.github.horonet.net.config.Iface;
import io.github.horonet.net.config.RouterConfig;
import io.github.horonet.net.config.SwitchConfig;
import io.github.horonet.scenario.ScenarioBlockEntity;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.server.level.ServerLevel;

/**
 * CONTROL commands (docs/commands-0.14.md §4): the one implementation shared by the scenario controller and the
 * {@code control IP|NAME COMMAND} line of PCs / tablets (package C). The caller checks reach first
 * ({@link #send} does both).
 *
 * <p>Accepted lines: relay {@code on | off | toggle | pulse [TICKS] | set N | set pulse TICKS}; activator
 * {@code use | on | off | pulse [TICKS]}; {@code service [dhcp|dns|radio|scenario] on|off} on DHCP / DNS servers,
 * access points / repeaters and scenario controllers; {@code shutdown PORT} / {@code no shutdown PORT} on routers
 * and switches. Results are English one-liners; failures start with {@code "%"}.
 */
public final class Control {
    public static final int MAX_LINE = 64;

    private Control() {}

    /** What {@link #send} did: reached + the target's answer, or the reason it was not reached. */
    public record Sent(boolean ok, String output, String reason, String detail) {
        /** One line for command prompts / status lines. */
        public String text() {
            if (!reason.isEmpty()) {
                return "% Unreachable: " + Remote.shortReason(reason, detail);
            }
            return output;
        }
    }

    /** Is this answer of {@link #apply} a failure? */
    public static boolean failed(String result) {
        return result == null || result.startsWith("%");
    }

    /**
     * Resolves target from {@code from}, checks CONTROL both ways (ACLs apply) and runs the command there.
     * Infrastructure (everything but relays, activators and sensors) obeys only devices of its own owner.
     */
    public static Sent send(ServerLevel level, NetHost from, String target, String cmd) {
        Remote.Found f = Remote.find(level, from, target, Proto.CONTROL);
        if (!f.ok()) {
            return new Sent(false, "", f.reason(), f.detail());
        }
        if (!mayControl(from, f.host())) {
            NetDeviceBlockEntity be = f.host().device();
            String who = be == null || be.ownerName().isEmpty() ? "another player" : be.ownerName();
            return new Sent(false, "% Access denied: " + f.host().hostname() + " belongs to " + who
                    + " (CONTROL of infrastructure needs the same owner)", "", "");
        }
        String out = apply(level, f.host(), cmd, from.hostname());
        return new Sent(!failed(out), out, "", "");
    }

    /**
     * Ownership rule of CONTROL: relays, activators and sensors are governed by reachability / ACLs only; every
     * other kind (routers, switches, radios, servers, scenario controllers, PCs, terminals, storage interfaces)
     * accepts CONTROL only from a device of the same owner (a tablet's owner is its player).
     */
    public static boolean mayControl(NetHost from, NetHost target) {
        Kind k = target.kind();
        if (k.isActuator() || k.isSensor()) {
            return true;
        }
        java.util.UUID a = from.ownerId();
        return a != null && a.equals(target.ownerId());
    }

    /** Runs one CONTROL line on the target (no reach check). */
    public static String apply(ServerLevel level, NetHost target, String cmd) {
        return apply(level, target, cmd, "");
    }

    /** As {@link #apply(ServerLevel, NetHost, String)}; from (a hostname) goes into the target's event log. */
    public static String apply(ServerLevel level, NetHost target, String cmd, String from) {
        String line = cmd == null ? "" : cmd.trim().replaceAll("\\s+", " ");
        if (line.isEmpty()) {
            return "% Incomplete command.";
        }
        if (line.length() > MAX_LINE) {
            line = line.substring(0, MAX_LINE);
        }
        NetDeviceBlockEntity be = target.device();
        if (be == null || be.isRemoved() || be.getLevel() != level) {
            return "% " + target.hostname() + " does not accept CONTROL commands";
        }
        String[] w = line.toLowerCase(Locale.ROOT).split(" ");
        String out;
        if (w[0].equals("service")) {
            out = service(be, w);
        } else if (w[0].equals("shutdown") || (w[0].equals("no") && w.length > 1 && w[1].equals("shutdown"))) {
            boolean shut = w[0].equals("shutdown");
            String port = String.join("", Arrays.copyOfRange(w, shut ? 1 : 2, w.length));
            out = shutdown(be, port, shut);
        } else if (be instanceof ActuatorBlockEntity a) {
            out = a.control(line);
        } else {
            out = "% Unknown command for " + be.kind().id() + ": " + w[0];
        }
        if (!failed(out)) {
            be.logEvent("%CONTROL-5-CMD: " + line + (from.isEmpty() ? "" : " from " + from));
        }
        return out;
    }

    // ------------------------------------------------------------------ service on|off

    private static String service(NetDeviceBlockEntity be, String[] w) {
        if (w.length < 2) {
            return "% Incomplete command.";
        }
        String name = w.length >= 3 ? w[1] : "";
        String state = w[w.length - 1];
        if (!state.equals("on") && !state.equals("off")) {
            return "% Invalid input: expected on|off";
        }
        boolean on = state.equals("on");
        Kind k = be.kind();
        String own = switch (k) {
            case DHCP_SERVER -> "dhcp";
            case DNS_SERVER -> "dns";
            case ACCESS_POINT, WIFI_REPEATER -> "radio";
            case SCENARIO -> "scenario";
            default -> "";
        };
        if (own.isEmpty()) {
            return "% " + be.hostname() + " has no service to switch";
        }
        if (!name.isEmpty() && !name.equals(own)) {
            return "% " + be.hostname() + " has no service " + name + " (it has " + own + ")";
        }
        switch (k) {
            case DHCP_SERVER -> {
                if (be.dhcp != null) {
                    be.dhcp.enabled = on;
                }
            }
            case DNS_SERVER -> {
                if (be.dns != null) {
                    be.dns.enabled = on;
                }
            }
            case ACCESS_POINT, WIFI_REPEATER -> {
                if (be.wifi != null) {
                    be.wifi.radio = on;
                }
            }
            case SCENARIO -> {
                if (be instanceof ScenarioBlockEntity s) {
                    s.setService(on);
                }
            }
            default -> { }
        }
        be.configChanged();
        return "service " + own + " " + state;
    }

    // ------------------------------------------------------------------ shutdown PORT

    private static String shutdown(NetDeviceBlockEntity be, String port, boolean shut) {
        if (port.isEmpty()) {
            return "% Incomplete command.";
        }
        if (be.router != null) {
            int[] ps = routerPort(port);
            Iface f = ps == null ? null : be.router.iface(ps[0], ps[1]);
            if (f == null) {
                return "% Invalid interface " + port;
            }
            f.shutdown = shut;
            be.configChanged();
            return RouterConfig.ifaceName(ps[0], ps[1]) + (shut ? " administratively down" : " up");
        }
        if (be.sw != null) {
            SwitchConfig sw = be.sw;
            if (port.startsWith("vlan") || port.startsWith("vl")) {
                String n = port.replaceAll("^[a-z]+", "");
                if (!n.equals(String.valueOf(sw.sviVlan))) {
                    return "% Invalid interface " + port;
                }
                sw.sviShutdown = shut;
                be.configChanged();
                return "Vlan" + sw.sviVlan + (shut ? " administratively down" : " up");
            }
            int n = switchPort(port);
            if (n < 1 || n > SwitchConfig.PORTS) {
                return "% Invalid interface " + port;
            }
            sw.ports[n - 1].shutdown = shut;
            be.configChanged();
            return "Fa0/" + n + (shut ? " administratively down" : " up");
        }
        return "% " + be.hostname() + " has no ports to shut down";
    }

    /** "gi0/2", "g0/2", "gigabitethernet0/2.10" -> {port, sub}, or null. */
    private static int[] routerPort(String p) {
        String rest = strip(p, "gigabitethernet", "gi", "g");
        if (rest == null || !rest.startsWith("0/")) {
            return null;
        }
        rest = rest.substring(2);
        int dot = rest.indexOf('.');
        try {
            int port = Integer.parseInt(dot < 0 ? rest : rest.substring(0, dot));
            int sub = dot < 0 ? 0 : Integer.parseInt(rest.substring(dot + 1));
            return port >= 0 && port < RouterConfig.PORTS && sub >= 0 && sub <= 9999 ? new int[] {port, sub} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "fa0/3", "f0/3", "fastethernet0/3" -> 3, or -1. */
    private static int switchPort(String p) {
        String rest = strip(p, "fastethernet", "fa", "f");
        if (rest == null || !rest.startsWith("0/")) {
            return -1;
        }
        try {
            return Integer.parseInt(rest.substring(2));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String strip(String s, String... prefixes) {
        for (String p : prefixes) {
            if (s.startsWith(p)) {
                return s.substring(p.length());
            }
        }
        return null;
    }
}
