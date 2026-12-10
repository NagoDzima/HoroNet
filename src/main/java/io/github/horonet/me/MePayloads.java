package io.github.horonet.me;

import io.github.horonet.HoroNet;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** Packets of the ME terminals (registered by {@code Network.register}). */
public final class MePayloads {
    private MePayloads() {}

    /** One terminal list entry: the item (count 1), how many are stored, craftable (ME-2). */
    public record Entry(ItemStack key, long count, boolean craftable) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                ItemStack.STREAM_CODEC, Entry::key,
                ByteBufCodecs.VAR_LONG, Entry::count,
                ByteBufCodecs.BOOL, Entry::craftable,
                Entry::new);
    }

    /**
     * Server -> client: terminal contents. reset = forget the list first (start of a full sync); otherwise the
     * entries are deltas (count 0 and not craftable = gone). info = grid status (bytes, types, online, reason).
     */
    public record ListSync(int containerId, boolean reset, List<Entry> entries, CompoundTag info)
            implements CustomPacketPayload {
        public static final int PAGE = 256;
        public static final Type<ListSync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "me_list"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ListSync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ListSync::containerId,
                ByteBufCodecs.BOOL, ListSync::reset,
                Entry.STREAM_CODEC.apply(ByteBufCodecs.list(PAGE)), ListSync::entries,
                ByteBufCodecs.COMPOUND_TAG, ListSync::info,
                ListSync::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client -> server: a click on a terminal entry (key may be empty for clicks on free space). */
    public record Click(int containerId, ItemStack key, int action) implements CustomPacketPayload {
        public static final Type<Click> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "me_click"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Click> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Click::containerId,
                ItemStack.OPTIONAL_STREAM_CODEC, Click::key,
                ByteBufCodecs.VAR_INT, Click::action,
                Click::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client -> server: fill the crafting grid with these inputs (9 positions, alternatives each). */
    public record Fill(int containerId, List<List<ItemStack>> inputs, boolean max) implements CustomPacketPayload {
        public static final int MAX_ALTERNATIVES = 64;
        public static final Type<Fill> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "me_fill"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Fill> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Fill::containerId,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ALTERNATIVES)).apply(ByteBufCodecs.list(9)),
                Fill::inputs,
                ByteBufCodecs.BOOL, Fill::max,
                Fill::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(ListSync.TYPE, ListSync.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.me.MeClient.handleList(payload));
        registrar.playToServer(Click.TYPE, Click.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof MeTerminalMenu menu && menu.containerId == payload.containerId()) {
                menu.handleClick(player, payload.key(), payload.action());
            }
        });
        registrar.playToServer(Fill.TYPE, Fill.STREAM_CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof MeTerminalMenu menu && menu.containerId == payload.containerId()) {
                menu.handleFill(player, payload.inputs(), payload.max());
            }
        });
    }
}
