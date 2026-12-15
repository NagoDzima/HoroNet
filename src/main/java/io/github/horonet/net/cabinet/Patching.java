package io.github.horonet.net.cabinet;

import io.github.horonet.HoroNet;
import io.github.horonet.net.wire.Ports;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Plugging patch cords by hand (server side): click a free port, then another one within 30 seconds, in the same
 * cabinet or one of the same owner within {@link CabinetBlockEntity#MAX_CORD} blocks. Sneak-click unplugs.
 */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class Patching {
    private static final long TIMEOUT = 600;
    private static final Map<UUID, Selection> SELECTED = new HashMap<>();

    private record Selection(GlobalPos cabinet, int port, long time) {
    }

    private Patching() {}

    public static void click(ServerPlayer player, CabinetBlockEntity cabinet, int port, boolean sneak) {
        ServerLevel level = player.serverLevel();
        if (!cabinet.claim(player) || !player.mayBuild()) {
            say(player, Component.translatable("horonet.device.owner_only", cabinet.ownerName()));
            return;
        }
        if (!cabinet.mayManage(player, port)) {
            say(player, Component.translatable("horonet.device.owner_only", cabinet.managerName(port)));
            return;
        }
        BlockPos pos = cabinet.getBlockPos();
        if (sneak) {
            if (cabinet.cord(port) == null) {
                say(player, Component.translatable(cabinet.wireAt(port) != null ? "horonet.cabinet.patch.wired"
                        : "horonet.cabinet.patch.free", cabinet.portName(port)));
                return;
            }
            say(player, Component.translatable("horonet.cabinet.patch.unplugged", cabinet.portName(port)));
            cabinet.disconnect(port);
            sound(level, pos, 0.8f);
            return;
        }
        if (busy(level, cabinet, port)) {
            say(player, Component.translatable("horonet.cabinet.patch.busy", cabinet.portName(port)));
            return;
        }
        GlobalPos here = GlobalPos.of(level.dimension(), pos.immutable());
        long now = level.getGameTime();
        Selection first = SELECTED.get(player.getUUID());
        if (first == null || now - first.time() > TIMEOUT || now < first.time()
                || first.cabinet().dimension() != level.dimension()) {
            SELECTED.put(player.getUUID(), new Selection(here, port, now));
            say(player, Component.translatable("horonet.cabinet.patch.selected", cabinet.portName(port)));
            sound(level, pos, 1.4f);
            return;
        }
        SELECTED.remove(player.getUUID());
        if (first.cabinet().equals(here) && first.port() == port) {
            say(player, Component.translatable("horonet.cabinet.patch.cancelled"));
            return;
        }
        BlockPos from = first.cabinet().pos();
        if (from.distSqr(pos) > CabinetBlockEntity.MAX_CORD * CabinetBlockEntity.MAX_CORD) {
            say(player, Component.translatable("horonet.cabinet.patch.too_far", (int) CabinetBlockEntity.MAX_CORD));
            return;
        }
        if (!level.isLoaded(from) || !(level.getBlockEntity(from) instanceof CabinetBlockEntity other)
                || !other.ports().containsKey(first.port()) || busy(level, other, first.port())) {
            say(player, Component.translatable("horonet.cabinet.patch.first_gone"));
            return;
        }
        if (!Objects.equals(other.owner(), cabinet.owner())) {
            say(player, Component.translatable("horonet.cabinet.patch.other_owner"));
            return;
        }
        if (!other.mayManage(player, first.port())) { // the shelf may hold another device by now
            say(player, Component.translatable("horonet.device.owner_only", other.managerName(first.port())));
            return;
        }
        Component a = other.portName(first.port());
        other.connect(first.port(), cabinet, port);
        say(player, Component.translatable("horonet.cabinet.patch.done", a, cabinet.portName(port)));
        sound(level, pos, 1.8f);
    }

    /** A cord or a free wire is on the port (one rule for cables, cords and wires: {@link Ports}). */
    private static boolean busy(ServerLevel level, CabinetBlockEntity cabinet, int port) {
        return Ports.occupied(level, new io.github.horonet.net.wire.WireEnd(cabinet.getBlockPos(), true, port, 0));
    }

    private static void say(ServerPlayer player, Component text) {
        player.displayClientMessage(text, true);
    }

    private static void sound(ServerLevel level, BlockPos pos, float pitch) {
        level.playSound(null, pos, SoundEvents.TRIPWIRE_CLICK_ON, SoundSource.BLOCKS, 0.6f, pitch);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SELECTED.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SELECTED.clear();
    }
}
