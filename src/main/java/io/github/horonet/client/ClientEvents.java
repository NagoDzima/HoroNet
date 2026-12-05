package io.github.horonet.client;

import io.github.horonet.HoroNet;
import io.github.horonet.network.InventoryOpenPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = HoroNet.MODID, value = Dist.CLIENT)
public final class ClientEvents {
    private ClientEvents() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        ClientPanels.tick();
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        ClientPanels.paintDirty();
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientPanels.clear();
        ClientPins.clear();
        ClientBinding.clear();
    }

    // Vanilla does not tell the server when the inventory (E) is opened, so we do.

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof InventoryScreen) {
            if (ClientBinding.shouldOpenManager()) {
                // E near your Window Manager: open that instead (Shift + E still opens the normal inventory)
                event.setCanceled(true);
                ClientBinding.openManager();
                return;
            }
            sendInventory(true);
        }
    }

    @SubscribeEvent
    public static void onScreenClosing(ScreenEvent.Closing event) {
        if (event.getScreen() instanceof InventoryScreen) {
            sendInventory(false);
        }
    }

    private static void sendInventory(boolean open) {
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new InventoryOpenPayload(open));
        }
    }
}
