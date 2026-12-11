package io.github.horonet.me;

import io.github.horonet.HoroNet;
import io.github.horonet.net.Kind;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Blocks, items, block entities, menus and data components of ME storage (registered from HoroRegistry). */
public final class MeRegistry {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HoroNet.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HoroNet.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HoroNet.MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, HoroNet.MODID);
    public static final DeferredRegister.DataComponents COMPONENTS = DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, HoroNet.MODID);

    /** Creative tab order. */
    private static final List<DeferredItem<? extends Item>> TAB_ITEMS = new ArrayList<>();

    private static BlockBehaviour.Properties machine() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.5f, 6f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .lightLevel(state -> 4);
    }

    private static <B extends net.minecraft.world.level.block.Block> DeferredBlock<B> block(String id,
                                                                                           java.util.function.Supplier<B> f) {
        DeferredBlock<B> b = BLOCKS.register(id, f);
        DeferredItem<BlockItem> item = ITEMS.registerSimpleBlockItem(b);
        TAB_ITEMS.add(item);
        return b;
    }

    // ---- data components
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<UUID>> CELL_ID =
            COMPONENTS.registerComponentType("cell_id",
                    b -> b.persistent(UUIDUtil.CODEC).networkSynchronized(UUIDUtil.STREAM_CODEC));
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<MeCellItem.Summary>> CELL_SUMMARY =
            COMPONENTS.registerComponentType("cell_summary",
                    b -> b.persistent(MeCellItem.Summary.CODEC).networkSynchronized(MeCellItem.Summary.STREAM_CODEC));

    // ---- blocks
    public static final DeferredBlock<MeBlocks.Plain> CONTROLLER = block("me_controller",
            () -> new MeBlocks.Plain(machine(), Kind.ME_CONTROLLER, MeControllerBlockEntity::new));
    public static final DeferredBlock<MeBlocks.Drive> DRIVE = block("me_drive",
            () -> new MeBlocks.Drive(machine(), Kind.ME_DRIVE, MeDriveBlockEntity::new));
    public static final DeferredBlock<MeBlocks.Plain> TERMINAL = block("me_terminal",
            () -> new MeBlocks.Plain(machine(), Kind.ME_TERMINAL, MeTerminalBlockEntity::new));
    public static final DeferredBlock<MeBlocks.Plain> CRAFTING_TERMINAL = block("me_crafting_terminal",
            () -> new MeBlocks.Plain(machine(), Kind.ME_CRAFTING_TERMINAL, MeTerminalBlockEntity::new));
    public static final DeferredBlock<MeBlocks.Bus> IMPORT_BUS = block("me_import_bus",
            () -> new MeBlocks.Bus(machine(), Kind.ME_IMPORT_BUS, MeBusBlockEntity::new));
    public static final DeferredBlock<MeBlocks.Bus> EXPORT_BUS = block("me_export_bus",
            () -> new MeBlocks.Bus(machine(), Kind.ME_EXPORT_BUS, MeBusBlockEntity::new));

    // ---- items
    private static DeferredItem<Item> component(String id) {
        DeferredItem<Item> i = ITEMS.registerSimpleItem(id);
        TAB_ITEMS.add(i);
        return i;
    }

    private static DeferredItem<MeCellItem> cell(String id, long bytes, String tier) {
        DeferredItem<MeCellItem> i = ITEMS.registerItem(id, p -> new MeCellItem(p, bytes, tier),
                new Item.Properties().stacksTo(1));
        TAB_ITEMS.add(i);
        return i;
    }

    public static final DeferredItem<Item> COMPONENT_1K = component("storage_component_1k");
    public static final DeferredItem<Item> COMPONENT_4K = component("storage_component_4k");
    public static final DeferredItem<Item> COMPONENT_16K = component("storage_component_16k");
    public static final DeferredItem<Item> COMPONENT_64K = component("storage_component_64k");
    public static final DeferredItem<MeCellItem> CELL_1K = cell("storage_cell_1k", 1024, "1k");
    public static final DeferredItem<MeCellItem> CELL_4K = cell("storage_cell_4k", 4096, "4k");
    public static final DeferredItem<MeCellItem> CELL_16K = cell("storage_cell_16k", 16384, "16k");
    public static final DeferredItem<MeCellItem> CELL_64K = cell("storage_cell_64k", 65536, "64k");

    // ---- block entities
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeControllerBlockEntity>> CONTROLLER_BE =
            BLOCK_ENTITIES.register("me_controller",
                    () -> BlockEntityType.Builder.of(MeControllerBlockEntity::new, CONTROLLER.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeDriveBlockEntity>> DRIVE_BE =
            BLOCK_ENTITIES.register("me_drive",
                    () -> BlockEntityType.Builder.of(MeDriveBlockEntity::new, DRIVE.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeTerminalBlockEntity>> TERMINAL_BE =
            BLOCK_ENTITIES.register("me_terminal", () -> BlockEntityType.Builder.of(MeTerminalBlockEntity::new,
                    TERMINAL.get(), CRAFTING_TERMINAL.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MeBusBlockEntity>> BUS_BE =
            BLOCK_ENTITIES.register("me_bus", () -> BlockEntityType.Builder.of(MeBusBlockEntity::new,
                    IMPORT_BUS.get(), EXPORT_BUS.get()).build(null));

    // ---- menus
    public static final DeferredHolder<MenuType<?>, MenuType<MeTerminalMenu>> TERMINAL_MENU =
            MENUS.register("me_terminal", () -> IMenuTypeExtension.create(MeTerminalMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<MeDriveMenu>> DRIVE_MENU =
            MENUS.register("me_drive", () -> IMenuTypeExtension.create(MeDriveMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<MeBusMenu>> BUS_MENU =
            MENUS.register("me_bus", () -> IMenuTypeExtension.create(MeBusMenu::new));

    private MeRegistry() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        COMPONENTS.register(modBus);
        modBus.addListener(MeRegistry::tab);
        modBus.addListener(MeRegistry::capabilities);
        MeCli.register();
        io.github.horonet.me.craft.CraftRegistry.register(modBus); // ME-2: autocrafting
    }

    private static void tab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == HoroRegistry.TAB.getKey()) {
            for (DeferredItem<? extends Item> i : TAB_ITEMS) {
                event.accept(i.get());
            }
        }
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        // hoppers / pipes may insert and take cells (only cells fit, one per slot)
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, DRIVE_BE.get(), (be, side) -> new InvWrapper(be));
    }
}
