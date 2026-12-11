package io.github.horonet.me.craft;

import io.github.horonet.HoroNet;
import io.github.horonet.me.MeHooks;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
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

/** Registry of autocrafting (ME-2): patterns, pattern provider, assembler, crafting CPUs. Called from MeRegistry. */
public final class CraftRegistry {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(HoroNet.MODID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(HoroNet.MODID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, HoroNet.MODID);
    public static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, HoroNet.MODID);
    public static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, HoroNet.MODID);

    private static final List<DeferredItem<? extends Item>> TAB_ITEMS = new ArrayList<>();

    private static BlockBehaviour.Properties machine() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.5f, 6f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops()
                .lightLevel(state -> 4);
    }

    private static <B extends Block> DeferredBlock<B> block(String id, java.util.function.Supplier<B> f) {
        DeferredBlock<B> b = BLOCKS.register(id, f);
        DeferredItem<BlockItem> item = ITEMS.registerSimpleBlockItem(b);
        TAB_ITEMS.add(item);
        return b;
    }

    // ---- data component
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<PatternData>> PATTERN =
            COMPONENTS.registerComponentType("pattern",
                    b -> b.persistent(PatternData.CODEC).networkSynchronized(PatternData.STREAM_CODEC));

    // ---- blocks
    public static final DeferredBlock<CraftBlocks.Provider> PROVIDER = block("me_pattern_provider",
            () -> new CraftBlocks.Provider(machine()));
    public static final DeferredBlock<CraftBlocks.Assembler> ASSEMBLER = block("me_assembler",
            () -> new CraftBlocks.Assembler(machine()));
    public static final DeferredBlock<CraftBlocks.Cpu> CPU_1K = block("me_crafting_cpu_1k",
            () -> new CraftBlocks.Cpu(machine(), 1024, 1));
    public static final DeferredBlock<CraftBlocks.Cpu> CPU_4K = block("me_crafting_cpu_4k",
            () -> new CraftBlocks.Cpu(machine(), 4096, 2));
    public static final DeferredBlock<CraftBlocks.Cpu> CPU_16K = block("me_crafting_cpu_16k",
            () -> new CraftBlocks.Cpu(machine(), 16384, 3));
    public static final DeferredBlock<CraftBlocks.Cpu> CPU_64K = block("me_crafting_cpu_64k",
            () -> new CraftBlocks.Cpu(machine(), 65536, 4));

    // ---- items
    public static final DeferredItem<Item> BLANK_PATTERN = item("blank_pattern",
            ITEMS.registerSimpleItem("blank_pattern"));
    public static final DeferredItem<PatternItem> ENCODED_PATTERN = item("pattern",
            ITEMS.registerItem("pattern", PatternItem::new, new Item.Properties().stacksTo(1)));

    private static <I extends Item> DeferredItem<I> item(String id, DeferredItem<I> i) {
        TAB_ITEMS.add(i);
        return i;
    }

    // ---- block entities
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PatternProviderBlockEntity>> PROVIDER_BE =
            BLOCK_ENTITIES.register("me_pattern_provider",
                    () -> BlockEntityType.Builder.of(PatternProviderBlockEntity::new, PROVIDER.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AssemblerBlockEntity>> ASSEMBLER_BE =
            BLOCK_ENTITIES.register("me_assembler",
                    () -> BlockEntityType.Builder.of(AssemblerBlockEntity::new, ASSEMBLER.get()).build(null));
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CraftingCpuBlockEntity>> CPU_BE =
            BLOCK_ENTITIES.register("me_crafting_cpu", () -> BlockEntityType.Builder.of(CraftingCpuBlockEntity::new,
                    CPU_1K.get(), CPU_4K.get(), CPU_16K.get(), CPU_64K.get()).build(null));

    // ---- menus
    public static final DeferredHolder<MenuType<?>, MenuType<PatternProviderMenu>> PROVIDER_MENU =
            MENUS.register("me_pattern_provider", () -> IMenuTypeExtension.create(PatternProviderMenu::new));

    private CraftRegistry() {}

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
        COMPONENTS.register(modBus);
        modBus.addListener(CraftRegistry::tab);
        modBus.addListener(CraftRegistry::capabilities);
        MeHooks.setCrafting(CraftService.INSTANCE);
        CraftCli.register();
    }

    private static void tab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == HoroRegistry.TAB.getKey()) {
            for (DeferredItem<? extends Item> i : TAB_ITEMS) {
                event.accept(i.get());
            }
        }
    }

    private static void capabilities(RegisterCapabilitiesEvent event) {
        // hoppers may insert / take patterns (only encoded patterns fit, one per slot)
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, PROVIDER_BE.get(), (be, side) -> new InvWrapper(be));
    }
}
