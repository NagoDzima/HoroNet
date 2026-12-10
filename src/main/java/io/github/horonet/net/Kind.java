package io.github.horonet.net;

import java.util.Locale;
import javax.annotation.Nullable;

/**
 * Every kind of network device. The kind decides the ports, which config sections a device has and which
 * protocols it answers. Ids are stable (saved in NBT and sent to clients as {@link #id()}).
 */
public enum Kind {
    ROUTER(Role.ROUTER, "Router"),
    SWITCH(Role.SWITCH, "Switch"),
    ACCESS_POINT(Role.RADIO, "AccessPoint"),
    WIFI_REPEATER(Role.RADIO, "Repeater"),
    DHCP_SERVER(Role.HOST, "DHCP"),
    DNS_SERVER(Role.HOST, "DNS"),
    PC(Role.HOST, "PC"),
    TABLET(Role.HOST, "Tablet"),
    TERMINAL(Role.HOST, "Terminal"),
    STORAGE_INTERFACE(Role.HOST, "Storage"),
    SCENARIO(Role.HOST, "Scenario"),
    SMOKE_SENSOR(Role.SENSOR, "Smoke"),
    SOUND_SENSOR(Role.SENSOR, "Sound"),
    MOTION_SENSOR(Role.SENSOR, "Motion"),
    RAIN_SENSOR(Role.SENSOR, "Rain"),
    LIGHT_SENSOR(Role.SENSOR, "Light"),
    WATER_SENSOR(Role.SENSOR, "Water"),
    TEMPERATURE_SENSOR(Role.SENSOR, "Temp"),
    PLAYER_SENSOR(Role.SENSOR, "Player"),
    REDSTONE_SENSOR(Role.SENSOR, "Redstone"),
    RELAY(Role.ACTUATOR, "Relay"),
    ACTIVATOR(Role.ACTUATOR, "Activator"),
    // ---- ME storage system (0.15); hosts that talk the ME protocol to their controller
    ME_CONTROLLER(Role.HOST, "MEController"),
    ME_DRIVE(Role.HOST, "MEDrive"),
    ME_TERMINAL(Role.HOST, "METerminal"),
    ME_CRAFTING_TERMINAL(Role.HOST, "MECraftTerm"),
    ME_IMPORT_BUS(Role.HOST, "MEImport"),
    ME_EXPORT_BUS(Role.HOST, "MEExport"),
    ME_PATTERN_PROVIDER(Role.HOST, "MEPatterns"),
    ME_ASSEMBLER(Role.HOST, "MEAssembler"),
    ME_CRAFTING_CPU(Role.HOST, "MECpu");

    private enum Role { ROUTER, SWITCH, RADIO, HOST, SENSOR, ACTUATOR }

    private static final Kind[] VALUES = values();

    private final Role role;
    private final String defaultName;

    Kind(Role role, String defaultName) {
        this.role = role;
        this.defaultName = defaultName;
    }

    /** Lower-case id, e.g. "access_point". */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Hostname prefix before the short id, e.g. "Router" -> "Router-ab12". */
    public String defaultName() {
        return defaultName;
    }

    @Nullable
    public static Kind byId(String id) {
        for (Kind k : VALUES) {
            if (k.id().equals(id)) {
                return k;
            }
        }
        return null;
    }

    public static Kind byOrdinal(int i) {
        return i >= 0 && i < VALUES.length ? VALUES[i] : PC;
    }

    /** End devices with one NIC (Fa0 or Wlan0) and a {@code HostConfig}. Sensors and actuators are hosts too. */
    public boolean isHost() {
        return role == Role.HOST || role == Role.SENSOR || role == Role.ACTUATOR;
    }

    public boolean isRouter() {
        return role == Role.ROUTER;
    }

    public boolean isSwitch() {
        return role == Role.SWITCH;
    }

    /** Access point or Wi-Fi repeater: one wired port bridged to a radio. */
    public boolean isRadio() {
        return role == Role.RADIO;
    }

    public boolean isSensor() {
        return role == Role.SENSOR;
    }

    public boolean isActuator() {
        return role == Role.ACTUATOR;
    }

    /** A device of the ME storage system (controller, drive, terminals, buses, crafting blocks). */
    public boolean isMe() {
        return switch (this) {
            case ME_CONTROLLER, ME_DRIVE, ME_TERMINAL, ME_CRAFTING_TERMINAL, ME_IMPORT_BUS, ME_EXPORT_BUS,
                 ME_PATTERN_PROVIDER, ME_ASSEMBLER, ME_CRAFTING_CPU -> true;
            default -> false;
        };
    }

    /** Is this a block (everything but the tablet)? */
    public boolean isBlock() {
        return this != TABLET;
    }

    /** Can the block give a redstone signal (sensors, actuators, scenario controller)? */
    public boolean emitsRedstone() {
        return isSensor() || isActuator() || this == SCENARIO;
    }

    /** Has a comparator output (sensor value, storage fill level). */
    public boolean hasComparator() {
        return isSensor() || this == STORAGE_INTERFACE;
    }

    /** Directional block (FACING): the front face is not a port. */
    public boolean directional() {
        return this == STORAGE_INTERFACE || this == ACTIVATOR || this == ME_IMPORT_BUS || this == ME_EXPORT_BUS
                || this == ME_PATTERN_PROVIDER || this == ME_DRIVE;
    }

    /** Number of logical ports: router / switch 6, everything else 1. */
    public int ports() {
        return role == Role.ROUTER || role == Role.SWITCH ? 6 : 1;
    }

    /** Cisco-style port name. Hosts: "Fa0" wired, "Wlan0" wireless. */
    public String portName(int port, boolean wireless) {
        return switch (role) {
            case ROUTER -> "Gi0/" + port;
            case SWITCH -> "Fa0/" + (port + 1);
            case RADIO -> "Eth0";
            default -> wireless ? "Wlan0" : "Fa0";
        };
    }

    /** Does this kind of device answer this protocol at all (a service may still be switched off)? */
    public boolean accepts(Proto proto) {
        return switch (proto) {
            case ANY, ICMP, CONTROL -> true;
            case DHCP -> this == DHCP_SERVER;
            case DNS -> this == DNS_SERVER;
            case STORAGE -> this == STORAGE_INTERFACE;
            case TELEMETRY -> isSensor() || this == STORAGE_INTERFACE || this == ME_CONTROLLER;
            case ME -> this == ME_CONTROLLER;
            case MGMT -> this == ROUTER || this == SWITCH || this == DHCP_SERVER || this == DNS_SERVER || this == PC;
        };
    }
}
