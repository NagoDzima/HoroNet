package io.github.horonet.scenario;

import io.github.horonet.Config;
import io.github.horonet.HoroNet;
import io.github.horonet.net.DeviceUi;
import io.github.horonet.network.ScenarioData;
import io.github.horonet.network.ScenarioPayloads;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** The Scenario Controller screen on the server side: what it shows and the edits it asks for. */
@EventBusSubscriber(modid = HoroNet.MODID)
public final class ScenarioActions {
    private static final Map<UUID, Long> LAST = new HashMap<>();
    private static final Map<UUID, Long> LAST_REFRESH = new HashMap<>();

    private ScenarioActions() {}

    /**
     * Opens the rules screen of the controller at pos (e.g. from the device window's button). Anyone in range may
     * look; only players who may configure the controller can edit.
     */
    public static void open(ServerPlayer player, BlockPos pos) {
        if (!player.level().isLoaded(pos) || !(player.level().getBlockEntity(pos) instanceof ScenarioBlockEntity be)
                || !inRange(player, pos)) {
            return;
        }
        open(player, be);
    }

    static void open(ServerPlayer player, ScenarioBlockEntity be) {
        PacketDistributor.sendToPlayer(player, sync(player, be));
    }

    private static boolean inRange(ServerPlayer player, BlockPos pos) {
        double range = Config.SERVER.openRange.get();
        return player.distanceToSqr(Vec3.atCenterOf(pos)) <= range * range;
    }

    private static ScenarioPayloads.Sync sync(ServerPlayer player, ScenarioBlockEntity be) {
        String name = be.hostname();
        String address = be.address();
        return new ScenarioPayloads.Sync(be.getBlockPos(), be.canEdit(player), name.length() > 32 ? name.substring(0, 32) : name,
                address, !address.isEmpty(), be.serviceOn(), be.power(),
                be.scenarios().stream().map(ScenarioData::copy).toList());
    }

    public static void handle(ServerPlayer player, ScenarioPayloads.Edit e) {
        long now = player.level().getGameTime();
        boolean refresh = e.op() == ScenarioPayloads.Edit.REFRESH;
        Map<UUID, Long> guard = refresh ? LAST_REFRESH : LAST;
        Long last = guard.get(player.getUUID());
        if (last != null && now - last < (refresh ? 10 : 3) && now >= last) {
            return; // flood guard
        }
        guard.put(player.getUUID(), now);
        if (!player.level().isLoaded(e.pos()) || !(player.level().getBlockEntity(e.pos()) instanceof ScenarioBlockEntity be)
                || !inRange(player, e.pos())) {
            return;
        }
        if (refresh) {
            PacketDistributor.sendToPlayer(player, sync(player, be));
            return;
        }
        List<ScenarioData> list = be.scenarios();
        boolean valid = e.index() >= 0 && e.index() < list.size();
        if (!be.canEdit(player)) {
            player.displayClientMessage(Component.translatable("horonet.device.owner_only", be.ownerName()), true);
        } else {
            ScenarioData d = e.data().copy().clean();
            switch (e.op()) {
                case ScenarioPayloads.Edit.SAVE, ScenarioPayloads.Edit.HAND_TRIGGER, ScenarioPayloads.Edit.HAND_ACTION -> {
                    if (valid) {
                        if (e.op() != ScenarioPayloads.Edit.SAVE) {
                            ItemStack hand = player.getMainHandItem();
                            String id = hand.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(hand.getItem()).toString();
                            if (e.op() == ScenarioPayloads.Edit.HAND_TRIGGER) {
                                d.tItem = id;
                            } else {
                                d.aItem = id;
                            }
                        }
                        d.keepState(list.get(e.index()));
                        if (e.op() == ScenarioPayloads.Edit.SAVE) {
                            d.statusCode = ScenarioData.S_NONE; // a changed rule starts with a clean status
                            d.status = "";
                            d.statusArg = "";
                        }
                        list.set(e.index(), d);
                    }
                }
                case ScenarioPayloads.Edit.ADD -> {
                    if (list.size() < ScenarioPayloads.MAX) {
                        ScenarioData n = new ScenarioData();
                        n.name = "#" + (list.size() + 1);
                        list.add(n);
                    }
                }
                case ScenarioPayloads.Edit.DELETE -> {
                    if (valid) {
                        list.remove(e.index());
                    }
                }
                case ScenarioPayloads.Edit.RUN -> { // saves what is on the screen, then runs it once
                    if (valid) {
                        d.keepState(list.get(e.index()));
                        list.set(e.index(), d);
                        if (be.online()) {
                            be.run((ServerLevel) player.level(), d);
                        } else {
                            player.displayClientMessage(Component.translatable("horonet.scenario.offline"), true);
                        }
                    }
                }
                case ScenarioPayloads.Edit.SETTINGS -> {
                    DeviceUi.open(player, be);
                    return; // the device screen replaces this one
                }
                case ScenarioPayloads.Edit.SERVICE -> be.setService(!be.serviceOn());
                default -> { }
            }
            be.resetState();
            be.setChanged();
        }
        PacketDistributor.sendToPlayer(player, sync(player, be));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST.remove(event.getEntity().getUUID());
        LAST_REFRESH.remove(event.getEntity().getUUID());
    }
}
