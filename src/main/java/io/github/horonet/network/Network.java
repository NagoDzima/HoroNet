package io.github.horonet.network;

import io.github.horonet.client.ClientPanels;
import io.github.horonet.client.ClientPins;
import io.github.horonet.client.ClientPull;
import io.github.horonet.server.MenuTracker;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Network {
    private Network() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("17");
        io.github.horonet.me.MePayloads.register(registrar);
        io.github.horonet.me.craft.CraftPayloads.register(registrar);

        // Client handlers live in client-only classes; a lambda body is only linked when it
        // actually runs, which never happens on a dedicated server.
        registrar.playToClient(MenuViewPayload.TYPE, MenuViewPayload.STREAM_CODEC,
                (payload, context) -> ClientPanels.handle(payload));
        registrar.playToClient(PinViewPayload.TYPE, PinViewPayload.STREAM_CODEC,
                (payload, context) -> ClientPins.handleView(payload));
        registrar.playToClient(ActiveStatePayload.TYPE, ActiveStatePayload.STREAM_CODEC,
                (payload, context) -> ClientPins.handleActive(payload));

        registrar.playToClient(PullDonePayload.TYPE, PullDonePayload.STREAM_CODEC,
                (payload, context) -> ClientPull.handleDone(payload));

        registrar.playToServer(PullRequestPayload.TYPE, PullRequestPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        MenuTracker.onPull(player, payload.token(), payload.sets(), payload.inputs());
                    }
                });
        registrar.playToServer(InventoryOpenPayload.TYPE, InventoryOpenPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        MenuTracker.onInventoryScreen(player, payload.open());
                    }
                });
        registrar.playToServer(PinSlotPayload.TYPE, PinSlotPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        MenuTracker.onPinSlot(player, payload.pinId(), payload.slot(), payload.button(), payload.shift());
                    }
                });
        registrar.playToClient(WireDraftPayload.TYPE, WireDraftPayload.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.WireClient.handleDraft(payload));
        registrar.playToServer(WireRemovePayload.TYPE, WireRemovePayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.horonet.net.wire.Wires.onRemove(player, payload.id(), payload.segment());
                    }
                });
        registrar.playToClient(NetworkItemsPayload.TYPE, NetworkItemsPayload.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.ClientPull.handleNetwork(payload));
        registrar.playToClient(ScenarioPayloads.Sync.TYPE, ScenarioPayloads.Sync.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.ClientNet.openScenario(payload));
        registrar.playToServer(ScenarioPayloads.Edit.TYPE, ScenarioPayloads.Edit.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.horonet.scenario.ScenarioActions.handle(player, payload);
                    }
                });
        // device screens: config + status down, command lines up, CLI output down
        registrar.playToClient(DeviceSyncPayload.TYPE, DeviceSyncPayload.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.ClientDevices.handleSync(payload));
        registrar.playToClient(CliOutputPayload.TYPE, CliOutputPayload.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.ClientDevices.handleOutput(payload));
        registrar.playToServer(DeviceCommandPayload.TYPE, DeviceCommandPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.horonet.net.DeviceUi.handle(player, payload);
                    }
                });
        registrar.playToServer(DeviceClosePayload.TYPE, DeviceClosePayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.horonet.net.Lids.close(player, payload.pos());
                    }
                });
        registrar.playToClient(BoundManagerPayload.TYPE, BoundManagerPayload.STREAM_CODEC,
                (payload, context) -> io.github.horonet.client.ClientBinding.handle(payload));
        // both ways: client -> server "open my manager", server -> client "could not, open the inventory"
        registrar.playBidirectional(OpenBoundPayload.TYPE, OpenBoundPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        io.github.horonet.terminal.Binding.openBound(player);
                    } else {
                        io.github.horonet.client.ClientBinding.refused();
                    }
                });
        registrar.playToServer(ManagerLayoutPayload.TYPE, ManagerLayoutPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player
                            && player.containerMenu instanceof io.github.horonet.terminal.ManagerMenu menu
                            && menu.containerId == payload.containerId()) {
                        menu.applyLayout(player, payload.sides(), payload.ranks());
                    }
                });
        registrar.playToServer(PinActionPayload.TYPE, PinActionPayload.STREAM_CODEC,
                (payload, context) -> {
                    if (context.player() instanceof ServerPlayer player) {
                        MenuTracker.onPinAction(player, payload.action(), payload.pinId());
                    }
                });
    }
}
