package io.github.horonet;

import net.neoforged.neoforge.common.ModConfigSpec;
import org.apache.commons.lang3.tuple.Pair;

public final class Config {
    public static final Client CLIENT;
    public static final ModConfigSpec CLIENT_SPEC;
    public static final Server SERVER;
    public static final ModConfigSpec SERVER_SPEC;

    static {
        Pair<Client, ModConfigSpec> client = new ModConfigSpec.Builder().configure(Client::new);
        CLIENT = client.getLeft();
        CLIENT_SPEC = client.getRight();
        Pair<Server, ModConfigSpec> server = new ModConfigSpec.Builder().configure(Server::new);
        SERVER = server.getLeft();
        SERVER_SPEC = server.getRight();
    }

    private Config() {}

    /** How panels of OTHER players look on this client. */
    public static final class Client {
        public final ModConfigSpec.BooleanValue enabled;
        public final ModConfigSpec.DoubleValue radius;
        public final ModConfigSpec.DoubleValue maxArcDegrees;
        public final ModConfigSpec.DoubleValue blocksPerPixel;
        public final ModConfigSpec.DoubleValue heightFactor;
        public final ModConfigSpec.DoubleValue opacity;
        public final ModConfigSpec.DoubleValue maxDistance;
        public final ModConfigSpec.IntValue reservedSideSpace;
        public final ModConfigSpec.BooleanValue pullIngredients;

        Client(ModConfigSpec.Builder b) {
            b.push("panels");
            enabled = b.comment("Show the GUIs that other players have open.")
                    .define("enabled", true);
            radius = b.comment("Smallest distance from the player's centre to the panels, in blocks.",
                            "More windows make the arc wider, not tighter around the player.")
                    .defineInRange("arcRadius", 1.25, 0.5, 4.0);
            maxArcDegrees = b.comment("How far the panels may wrap around the player (degrees). Beyond this the arc gets a bigger radius.")
                    .defineInRange("maxArcDegrees", 100.0, 30.0, 300.0);
            blocksPerPixel = b.comment("Size of one GUI pixel in the world, in blocks (1/220 = 0.0045).")
                    .defineInRange("panelScale", 1.0 / 220.0, 0.002, 0.05);
            heightFactor = b.comment("Panel centre height as a fraction of the player's height.")
                    .defineInRange("panelHeight", 0.62, 0.2, 1.3);
            opacity = b.comment("Panel opacity (1 = solid).")
                    .defineInRange("panelOpacity", 0.55, 0.1, 1.0);
            maxDistance = b.comment("Panels further away than this (blocks) are not drawn.")
                    .defineInRange("maxDistance", 32.0, 4.0, 128.0);
            b.pop();
            b.push("windows");
            reservedSideSpace = b.comment("Space (GUI pixels) kept free on EACH side for JEI / EMI when windows",
                            "are placed side by side. Bigger value = fewer windows fit in a row.")
                    .defineInRange("reservedSideSpace", 80, 0, 400);
            pullIngredients = b.comment("JEI / EMI recipe fill also takes missing ingredients from your pinned chests.")
                    .define("pullIngredients", true);
            b.pop();
        }
    }

    /** What the server shares (per-world config, lives in serverconfig/). */
    public static final class Server {
        public final ModConfigSpec.BooleanValue shareContainers;
        public final ModConfigSpec.BooleanValue shareInventoryScreen;
        public final ModConfigSpec.BooleanValue hidePlayerInventorySlots;
        public final ModConfigSpec.BooleanValue sharePinnedWindows;
        public final ModConfigSpec.IntValue updateInterval;
        public final ModConfigSpec.IntValue maxPins;
        public final ModConfigSpec.DoubleValue pinRange;
        public final ModConfigSpec.BooleanValue allowIngredientPull;
        public final ModConfigSpec.BooleanValue vanillaPinsOnly;
        public final ModConfigSpec.IntValue maxCableLength;
        public final ModConfigSpec.DoubleValue wifiRange;
        public final ModConfigSpec.IntValue rebuildInterval;
        public final ModConfigSpec.IntValue maxDevicesPerLevel;
        public final ModConfigSpec.IntValue terminalMaxDevices;
        public final ModConfigSpec.DoubleValue openRange;
        public final ModConfigSpec.IntValue meBusInterval;
        public final ModConfigSpec.IntValue meBusItems;
        public final ModConfigSpec.IntValue meAssemblerTicks;
        public final ModConfigSpec.IntValue mePlanMaxWork;
        public final ModConfigSpec.IntValue mePlanTickBudget;

        Server(ModConfigSpec.Builder b) {
            b.push("sharing");
            shareContainers = b.comment("Share chests, furnaces, machines and other container GUIs.")
                    .define("shareContainers", true);
            shareInventoryScreen = b.comment("Share the player's own inventory screen (E). Off: privacy, less noise.")
                    .define("shareInventoryScreen", false);
            hidePlayerInventorySlots = b.comment("Do not show the 36 player inventory slots to others.")
                    .define("hidePlayerInventorySlots", false);
            sharePinnedWindows = b.comment("Also show the player's pinned windows next to the open one.")
                    .define("sharePinnedWindows", true);
            updateInterval = b.comment("How often (in ticks) open GUIs are checked for changes.")
                    .defineInRange("updateInterval", 2, 1, 20);
            b.pop();
            b.push("pins");
            maxPins = b.comment("How many windows one player may pin at the same time.")
                    .defineInRange("maxPins", 6, 1, 16);
            pinRange = b.comment("A pinned window closes when you walk further than this from its block (blocks).")
                    .defineInRange("pinRange", 16.0, 4.0, 64.0);
            allowIngredientPull = b.comment("Allow JEI / EMI recipe fill to take missing ingredients from pinned storages",
                            "(chests, barrels...; never from furnaces or machine outputs).")
                    .define("allowIngredientPull", true);
            vanillaPinsOnly = b.comment("Only vanilla blocks can be pinned from their window. Modded storages and",
                            "machines join a HoroNet network through a storage interface instead.")
                    .define("vanillaPinsOnly", true);
            b.pop();
            b.push("network");
            maxCableLength = b.comment("A cable segment longer than this (blocks) does not work (\"cable too long\").")
                    .defineInRange("maxCableLength", 100, 4, 512);
            wifiRange = b.comment("Range of an access point / Wi-Fi repeater radio (blocks, spherical).")
                    .defineInRange("wifiRange", 24.0, 4.0, 128.0);
            rebuildInterval = b.comment("The network is recomputed at least this often (ticks): Wi-Fi movement, DHCP leases.")
                    .defineInRange("rebuildInterval", 40, 10, 400);
            maxDevicesPerLevel = b.comment("At most this many network devices per dimension take part in the network.")
                    .defineInRange("maxDevicesPerLevel", 1024, 16, 8192);
            terminalMaxDevices = b.comment("How many devices a Network Terminal shows at once.")
                    .defineInRange("terminalMaxDevices", 16, 1, 64);
            openRange = b.comment("A device screen can be used (and a terminal opened with E) from this far away (blocks).")
                    .defineInRange("openRange", 32.0, 4.0, 128.0);
            b.pop();
            b.push("me");
            meBusInterval = b.comment("ME import / export buses work once every this many ticks.")
                    .defineInRange("busInterval", 20, 5, 200);
            meBusItems = b.comment("Default number of items an ME bus moves per operation (changeable per bus up to 64).")
                    .defineInRange("busItems", 8, 1, 64);
            meAssemblerTicks = b.comment("Ticks an ME assembler needs for one crafting run.")
                    .defineInRange("assemblerTicks", 8, 1, 200);
            mePlanMaxWork = b.comment("Crafting plans larger than this many steps fail as \"too complex\".")
                    .defineInRange("planMaxWork", 16384, 256, 262144);
            mePlanTickBudget = b.comment("Planning steps per server tick for crafting previews (all players together).")
                    .defineInRange("planTickBudget", 2048, 64, 65536);
            b.pop();
        }
    }
}
