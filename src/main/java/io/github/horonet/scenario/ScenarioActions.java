package io.github.horonet.scenario;

import io.github.horonet.Config;
import io.github.horonet.network.ScenarioData;
import io.github.horonet.network.ScenarioPayloads;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

/** The Scenario Controller screen on the server side: what it shows and the edits it asks for. */
public final class ScenarioActions {
    private static final Map<UUID, Long> LAST = new HashMap<>();

    private ScenarioActions() {}

    static void open(ServerPlayer player, ScenarioBlockEntity be) {
        PacketDistributor.sendToPlayer(player, sync(player, be));
    }

    /** ssid = the controller's hostname, subnet = first three parts of its address ("" when offline). */
    private static ScenarioPayloads.Sync sync(ServerPlayer player, ScenarioBlockEntity be) {
        String prefix = be.subnetPrefix();
        String name = be.hostname();
        return new ScenarioPayloads.Sync(be.getBlockPos(), be.canEdit(player), name.length() > 32 ? name.substring(0, 32) : name,
                prefix, !prefix.isEmpty(), be.powered() ? 15 : 0, be.scenarios().stream().map(ScenarioData::copy).toList());
    }

    public static void handle(ServerPlayer player, ScenarioPayloads.Edit e) {
        long now = player.level().getGameTime();
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < 3 && now >= last) {
            return; // flood guard
        }
        LAST.put(player.getUUID(), now);
        if (!player.level().isLoaded(e.pos()) || !(player.level().getBlockEntity(e.pos()) instanceof ScenarioBlockEntity be)) {
            return;
        }
        double range = Config.SERVER.openRange.get();
        if (player.distanceToSqr(Vec3.atCenterOf(e.pos())) > range * range) {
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
                        d.fired = list.get(e.index()).fired;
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
                        d.fired = list.get(e.index()).fired;
                        list.set(e.index(), d);
                        if (be.online()) {
                            be.run((ServerLevel) player.level(), d);
                        } else {
                            player.displayClientMessage(Component.translatable("horonet.scenario.offline"), true);
                        }
                    }
                }
                default -> { }
            }
            be.resetState();
            be.setChanged();
        }
        PacketDistributor.sendToPlayer(player, sync(player, be));
    }
}
