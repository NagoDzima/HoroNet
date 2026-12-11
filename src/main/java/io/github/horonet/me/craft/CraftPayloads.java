package io.github.horonet.me.craft;

import io.github.horonet.HoroNet;
import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Packets of autocrafting (all tied to an open ME terminal by its container id). The client only asks; plans, jobs
 * and patterns are made and checked on the server.
 */
public final class CraftPayloads {
    public static final int MAX_ROWS = 512;
    public static final int MAX_CPUS = 32;
    public static final int MAX_JOBS = 16;
    public static final int MAX_JOB_ROWS = 48;
    public static final long MAX_AMOUNT = 1_000_000;

    private CraftPayloads() {}

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, path);
    }

    /** One item line: plan (a = from stock, b = to craft, c = missing), job (a = held, b = to make, c = in progress). */
    public record Row(ItemStack key, long a, long b, long c) {
        public static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ItemStack.OPTIONAL_STREAM_CODEC, Row::key,
                ByteBufCodecs.VAR_LONG, Row::a,
                ByteBufCodecs.VAR_LONG, Row::b,
                ByteBufCodecs.VAR_LONG, Row::c,
                Row::new);
    }

    public record CpuInfo(String name, long bytes, int threads, boolean busy) {
        public static final StreamCodec<RegistryFriendlyByteBuf, CpuInfo> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64), CpuInfo::name,
                ByteBufCodecs.VAR_LONG, CpuInfo::bytes,
                ByteBufCodecs.VAR_INT, CpuInfo::threads,
                ByteBufCodecs.BOOL, CpuInfo::busy,
                CpuInfo::new);
    }

    public record JobInfo(int id, String cpu, ItemStack target, long amount, int percent, String reason, String detail,
                          List<Row> rows) {
        public static final StreamCodec<RegistryFriendlyByteBuf, JobInfo> STREAM_CODEC = StreamCodec.of(
                (buf, j) -> {
                    buf.writeVarInt(j.id);
                    buf.writeUtf(j.cpu, 64);
                    ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, j.target);
                    buf.writeVarLong(j.amount);
                    buf.writeVarInt(j.percent);
                    buf.writeUtf(j.reason, 96);
                    buf.writeUtf(j.detail, 96);
                    Row.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_JOB_ROWS)).encode(buf, j.rows);
                },
                buf -> new JobInfo(buf.readVarInt(), buf.readUtf(64), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf),
                        buf.readVarLong(), buf.readVarInt(), buf.readUtf(96), buf.readUtf(96),
                        Row.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_JOB_ROWS)).decode(buf)));
    }

    // ------------------------------------------------------------------ client -> server

    /** Encode the pattern draft onto a blank pattern (pattern mode of the crafting terminal). */
    public record Encode(int containerId, boolean processing, boolean substitutes, List<ItemStack> inputs,
                         List<ItemStack> outputs) implements CustomPacketPayload {
        public static final Type<Encode> TYPE = new Type<>(id("me_encode"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Encode> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Encode::containerId,
                ByteBufCodecs.BOOL, Encode::processing,
                ByteBufCodecs.BOOL, Encode::substitutes,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(PatternData.MAX_INPUTS)), Encode::inputs,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(PatternData.MAX_OUTPUTS)), Encode::outputs,
                Encode::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** PLAN (key, amount), START (key, amount, cpu name or ""), JOBS (refresh the job list), CANCEL (job). */
    public record Request(int containerId, int op, ItemStack key, long amount, String cpu, int job)
            implements CustomPacketPayload {
        public static final int PLAN = 0;
        public static final int START = 1;
        public static final int JOBS = 2;
        public static final int CANCEL = 3;
        public static final Type<Request> TYPE = new Type<>(id("me_craft_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::containerId,
                ByteBufCodecs.VAR_INT, Request::op,
                ItemStack.OPTIONAL_STREAM_CODEC, Request::key,
                ByteBufCodecs.VAR_LONG, Request::amount,
                ByteBufCodecs.stringUtf8(64), Request::cpu,
                ByteBufCodecs.VAR_INT, Request::job,
                Request::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    // ------------------------------------------------------------------ server -> client

    /** Open the amount dialog for a craftable key (middle click). */
    public record OpenAmount(int containerId, ItemStack key) implements CustomPacketPayload {
        public static final Type<OpenAmount> TYPE = new Type<>(id("me_craft_amount"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenAmount> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, OpenAmount::containerId,
                ItemStack.OPTIONAL_STREAM_CODEC, OpenAmount::key,
                OpenAmount::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The preview of a plan. error = lang key ("" = fine); rows capped at {@link #MAX_ROWS}. */
    public record PlanResult(int containerId, ItemStack key, long amount, List<Row> rows, long bytes, List<CpuInfo> cpus,
                             String error) implements CustomPacketPayload {
        public static final Type<PlanResult> TYPE = new Type<>(id("me_craft_plan"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlanResult> STREAM_CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.containerId);
                    ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, p.key);
                    buf.writeVarLong(p.amount);
                    Row.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ROWS)).encode(buf, p.rows);
                    buf.writeVarLong(p.bytes);
                    CpuInfo.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CPUS)).encode(buf, p.cpus);
                    buf.writeUtf(p.error, 96);
                },
                buf -> new PlanResult(buf.readVarInt(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarLong(),
                        Row.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_ROWS)).decode(buf), buf.readVarLong(),
                        CpuInfo.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_CPUS)).decode(buf), buf.readUtf(96)));

        public boolean ok() {
            if (!error.isEmpty()) {
                return false;
            }
            for (Row r : rows) {
                if (r.c() > 0) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The jobs of the terminal's grid. */
    public record Jobs(int containerId, List<JobInfo> jobs) implements CustomPacketPayload {
        public static final Type<Jobs> TYPE = new Type<>(id("me_craft_jobs"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Jobs> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Jobs::containerId,
                JobInfo.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_JOBS)), Jobs::jobs,
                Jobs::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    static <T> List<T> cap(List<T> l, int n) {
        return l.size() <= n ? l : new ArrayList<>(l.subList(0, n));
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Encode.TYPE, Encode.STREAM_CODEC, (p, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof MeTerminalMenu menu && menu.containerId == p.containerId()) {
                PatternEncoding.encode(player, menu, p);
            }
        });
        registrar.playToServer(Request.TYPE, Request.STREAM_CODEC, (p, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof MeTerminalMenu menu && menu.containerId == p.containerId()) {
                CraftService.handle(player, menu, p);
            }
        });
        registrar.playToClient(OpenAmount.TYPE, OpenAmount.STREAM_CODEC,
                (p, context) -> io.github.horonet.client.me.craft.CraftClient.openAmount(p));
        registrar.playToClient(PlanResult.TYPE, PlanResult.STREAM_CODEC,
                (p, context) -> io.github.horonet.client.me.craft.CraftClient.plan(p));
        registrar.playToClient(Jobs.TYPE, Jobs.STREAM_CODEC,
                (p, context) -> io.github.horonet.client.me.craft.CraftClient.jobs(p));
    }
}
