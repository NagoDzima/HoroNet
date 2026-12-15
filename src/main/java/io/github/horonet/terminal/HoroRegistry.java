package io.github.horonet.terminal;

import io.github.horonet.HoroNet;
import io.github.horonet.net.CableBlock;
import io.github.horonet.net.CableBlockEntity;
import io.github.horonet.net.CableItem;
import io.github.horonet.net.DirectionalDeviceBlock;
import io.github.horonet.net.Kind;
import io.github.horonet.net.NetDeviceBlock;
import io.github.horonet.net.NetDeviceBlockEntity;
import io.github.horonet.net.TabletItem;
import io.github.horonet.net.cabinet.CabinetBlock;
import io.github.horonet.net.cabinet.CabinetBlockEntity;
import io.github.horonet.net.device.ActuatorBlockEntity;
import io.github.horonet.net.device.SensorBlockEntity;
import io.github.horonet.net.device.StorageInterfaceBlockEntity;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Everything HoroNet adds to the game: all network devices, cable, tablet, guide book, block entities, the
 * terminal menu and the creative tab. Final for 0.14: other packages add behaviour in their own classes.
 */
public final class HoroRegistry {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HoroNet.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HoroNet.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HoroNet.MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, HoroNet.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, HoroNet.MODID);
    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, HoroNet.MODID);

    /**
     * Which stored settings belong to a router / switch / server item: record id, kind and hostname only, since clients
     * see item components. The settings themselves are in {@link io.github.horonet.net.DeviceStore}.
     */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<CustomData>> DEVICE_DATA =
            COMPONENTS.registerComponentType("device", b -> b.persistent(CustomData.CODEC)
                    .networkSynchronized(CustomData.STREAM_CODEC));

    private static BlockBehaviour.Properties machine() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.5f, 6f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .lightLevel(state -> 4);
    }

    private static BlockBehaviour.Properties sensor() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(1.5f, 6f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }

    private static BlockBehaviour.Properties cable() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_GRAY)
                .strength(0.3f)
                .sound(SoundType.WOOL)
                .noOcclusion()
                .dynamicShape(); // depends on the block entity and the neighbours
    }

    /** All block items, in creative-tab order. */
    private static final List<DeferredItem<BlockItem>> BLOCK_ITEMS = new ArrayList<>();

    private static DeferredBlock<NetDeviceBlock> generic(String id, Kind kind, boolean legacyRouterType) {
        return block(id, () -> new NetDeviceBlock(machine(), kind, (pos, st) -> new NetDeviceBlockEntity(
                legacyRouterType ? ROUTER_BE.get() : DEVICE_BE.get(), pos, st)));
    }

    private static DeferredBlock<NetDeviceBlock> sensorBlock(String id, Kind kind) {
        return block(id, () -> new NetDeviceBlock(sensor(), kind, SensorBlockEntity::new));
    }

    private static <B extends net.minecraft.world.level.block.Block> DeferredBlock<B> block(String id,
                                                                                           java.util.function.Supplier<B> f) {
        DeferredBlock<B> b = BLOCKS.register(id, f);
        BLOCK_ITEMS.add(ITEMS.registerSimpleBlockItem(b));
        return b;
    }

    // ---- infrastructure (ids router / repeater / dhcp_server / dns_server / terminal / scenario_controller kept)
    public static final DeferredBlock<NetDeviceBlock> ROUTER = generic("router", Kind.ROUTER, true);
    public static final DeferredBlock<NetDeviceBlock> SWITCH = generic("switch", Kind.SWITCH, false);
    public static final DeferredBlock<NetDeviceBlock> ACCESS_POINT = generic("access_point", Kind.ACCESS_POINT, false);
    public static final DeferredBlock<NetDeviceBlock> REPEATER = generic("repeater", Kind.WIFI_REPEATER, false);
    public static final DeferredBlock<NetDeviceBlock> DHCP_SERVER = generic("dhcp_server", Kind.DHCP_SERVER, false);
    public static final DeferredBlock<NetDeviceBlock> DNS_SERVER = generic("dns_server", Kind.DNS_SERVER, false);
    public static final DeferredBlock<NetDeviceBlock> PC = generic("pc", Kind.PC, false);
    public static final DeferredBlock<TerminalBlock> TERMINAL = block("terminal", () -> new TerminalBlock(machine()));
    public static final DeferredBlock<DirectionalDeviceBlock> STORAGE_INTERFACE = block("storage_interface",
            () -> new DirectionalDeviceBlock(machine(), Kind.STORAGE_INTERFACE, StorageInterfaceBlockEntity::new));
    public static final DeferredBlock<io.github.horonet.scenario.ScenarioBlock> SCENARIO = block("scenario_controller",
            () -> new io.github.horonet.scenario.ScenarioBlock(machine()));

    // ---- sensors
    public static final DeferredBlock<NetDeviceBlock> SMOKE_SENSOR = sensorBlock("smoke_sensor", Kind.SMOKE_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> SOUND_SENSOR = sensorBlock("sound_sensor", Kind.SOUND_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> MOTION_SENSOR = sensorBlock("motion_sensor", Kind.MOTION_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> RAIN_SENSOR = sensorBlock("rain_sensor", Kind.RAIN_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> LIGHT_SENSOR = sensorBlock("light_sensor", Kind.LIGHT_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> WATER_SENSOR = sensorBlock("water_sensor", Kind.WATER_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> TEMPERATURE_SENSOR = sensorBlock("temperature_sensor", Kind.TEMPERATURE_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> PLAYER_SENSOR = sensorBlock("player_sensor", Kind.PLAYER_SENSOR);
    public static final DeferredBlock<NetDeviceBlock> REDSTONE_SENSOR = sensorBlock("redstone_sensor", Kind.REDSTONE_SENSOR);

    // ---- actuators
    public static final DeferredBlock<NetDeviceBlock> RELAY = block("relay",
            () -> new NetDeviceBlock(sensor(), Kind.RELAY, ActuatorBlockEntity::new));
    public static final DeferredBlock<DirectionalDeviceBlock> ACTIVATOR = block("activator",
            () -> new DirectionalDeviceBlock(sensor(), Kind.ACTIVATOR, ActuatorBlockEntity::new));

    // ---- server cabinet
    public static final DeferredBlock<CabinetBlock> CABINET = block("cabinet", () -> new CabinetBlock(machine()));

    // ---- cable, tablet, guide
    public static final DeferredBlock<CableBlock> CABLE = BLOCKS.register("cable", () -> new CableBlock(cable()));

    static { // same id and tab position as a plain block item, but sneak-use adds strands
        BLOCK_ITEMS.add(ITEMS.<BlockItem>register("cable",
                () -> new CableItem(CABLE.get(), new net.minecraft.world.item.Item.Properties())));
    }
    /** Free wires: one item per dye colour (wire_white ... wire_black). */
    public static final java.util.Map<net.minecraft.world.item.DyeColor, DeferredItem<io.github.horonet.net.wire.WireItem>> WIRES =
            new java.util.EnumMap<>(net.minecraft.world.item.DyeColor.class);

    static {
        for (net.minecraft.world.item.DyeColor c : net.minecraft.world.item.DyeColor.values()) {
            WIRES.put(c, ITEMS.registerItem("wire_" + c.getName(),
                    p -> new io.github.horonet.net.wire.WireItem(p, c)));
        }
    }
    public static final DeferredItem<TabletItem> TABLET = ITEMS.registerItem("tablet", TabletItem::new,
            new net.minecraft.world.item.Item.Properties().stacksTo(1));
    public static final DeferredItem<ManualItem> MANUAL = ITEMS.registerItem("manual", ManualItem::new,
            new net.minecraft.world.item.Item.Properties().stacksTo(1));

    // ---- block entities
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CabinetBlockEntity>> CABINET_BE =
            BLOCK_ENTITIES.register("cabinet",
                    () -> BlockEntityType.Builder.of(CabinetBlockEntity::new, CABINET.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CableBlockEntity>> CABLE_BE =
            BLOCK_ENTITIES.register("cable",
                    () -> BlockEntityType.Builder.of(CableBlockEntity::new, CABLE.get()).build(null));
    @SuppressWarnings("DataFlowIssue") // the data fixer type is unused for mod block entities
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NetDeviceBlockEntity>> ROUTER_BE =
            BLOCK_ENTITIES.register("router", () -> BlockEntityType.Builder.<NetDeviceBlockEntity>of(
                    (pos, st) -> new NetDeviceBlockEntity(HoroRegistry.ROUTER_BE.get(), pos, st), ROUTER.get()).build(null));
    /** Generic devices (id "net_node" kept from 0.13 for repeater / DHCP / DNS). */
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NetDeviceBlockEntity>> DEVICE_BE =
            BLOCK_ENTITIES.register("net_node", () -> BlockEntityType.Builder.<NetDeviceBlockEntity>of(
                    (pos, st) -> new NetDeviceBlockEntity(HoroRegistry.DEVICE_BE.get(), pos, st),
                    SWITCH.get(), ACCESS_POINT.get(), REPEATER.get(), DHCP_SERVER.get(), DNS_SERVER.get(), PC.get())
                    .build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TerminalBlockEntity>> TERMINAL_BE =
            BLOCK_ENTITIES.register("terminal",
                    () -> BlockEntityType.Builder.of(TerminalBlockEntity::new, TERMINAL.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<io.github.horonet.scenario.ScenarioBlockEntity>> SCENARIO_BE =
            BLOCK_ENTITIES.register("scenario_controller", () -> BlockEntityType.Builder.of(
                    io.github.horonet.scenario.ScenarioBlockEntity::new, SCENARIO.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StorageInterfaceBlockEntity>> STORAGE_INTERFACE_BE =
            BLOCK_ENTITIES.register("storage_interface", () -> BlockEntityType.Builder.of(
                    StorageInterfaceBlockEntity::new, STORAGE_INTERFACE.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SensorBlockEntity>> SENSOR_BE =
            BLOCK_ENTITIES.register("sensor", () -> BlockEntityType.Builder.of(SensorBlockEntity::new,
                    SMOKE_SENSOR.get(), SOUND_SENSOR.get(), MOTION_SENSOR.get(), RAIN_SENSOR.get(), LIGHT_SENSOR.get(),
                    WATER_SENSOR.get(), TEMPERATURE_SENSOR.get(), PLAYER_SENSOR.get(), REDSTONE_SENSOR.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ActuatorBlockEntity>> ACTUATOR_BE =
            BLOCK_ENTITIES.register("actuator", () -> BlockEntityType.Builder.of(ActuatorBlockEntity::new,
                    RELAY.get(), ACTIVATOR.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<ManagerMenu>> MANAGER_MENU =
            MENUS.register("terminal", () -> IMenuTypeExtension.create(ManagerMenu::new));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("horonet",
            () -> CreativeModeTab.builder()
                    .title(Component.translatable("itemGroup.horonet"))
                    .icon(() -> new ItemStack(ROUTER.get()))
                    .displayItems((params, out) -> {
                        out.accept(MANUAL.get());
                        out.accept(TABLET.get());
                        for (DeferredItem<BlockItem> i : BLOCK_ITEMS) {
                            out.accept(i.get());
                        }
                        for (DeferredItem<io.github.horonet.net.wire.WireItem> w : WIRES.values()) {
                            out.accept(w.get());
                        }
                    })
                    .build());

    private HoroRegistry() {}

    public static void register(IEventBus modBus) {
        // worlds from Holo Menus 0.9: the Window Manager became the Network Terminal
        ResourceLocation old = ResourceLocation.fromNamespaceAndPath("holomenus", "window_manager");
        ResourceLocation now = ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "terminal");
        BLOCKS.addAlias(old, now);
        ITEMS.addAlias(old, now);
        BLOCK_ENTITIES.addAlias(old, now);
        MENUS.addAlias(old, now);
        COMPONENTS.register(modBus);
        BLOCKS.register(modBus);
        io.github.horonet.me.MeRegistry.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        TABS.register(modBus);
    }
}
