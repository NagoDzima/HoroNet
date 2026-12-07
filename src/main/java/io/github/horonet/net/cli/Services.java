package io.github.horonet.net.cli;

import io.github.horonet.net.NetDeviceBlockEntity;
import java.util.List;
import java.util.Locale;

/** {@code service dhcp|dns|radio on|off} on a device's own console. */
final class Services {
    private Services() {}

    static void service(Ctx c, NetDeviceBlockEntity be, String what, boolean on) {
        switch (what) {
            case "dhcp" -> {
                if (be.dhcp == null) {
                    c.p("% This device has no DHCP service");
                    return;
                }
                be.dhcp.enabled = on;
            }
            case "dns" -> {
                if (be.dns == null) {
                    c.p("% This device has no DNS service");
                    return;
                }
                be.dns.enabled = on;
            }
            case "radio" -> {
                if (be.wifi == null) {
                    c.p("% This device has no radio");
                    return;
                }
                be.wifi.radio = on;
            }
            case "scenario" -> {
                List<String> r = Hooks.scenarioService(be, on);
                c.p(r);
                return;
            }
            default -> {
                c.p("% Unknown service " + what);
                return;
            }
        }
        be.configChanged();
        String svc = what.toUpperCase(Locale.ROOT);
        c.log("%SYS-5-SERVICE: " + svc + " service " + (on ? "enabled" : "disabled") + " from " + c.origin());
        c.p(svc + " service " + (on ? "on" : "off"));
    }
}
