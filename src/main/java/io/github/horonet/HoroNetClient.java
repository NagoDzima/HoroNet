package io.github.horonet;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Client-only entry point: adds the "Config" button in the mod list. */
@Mod(value = HoroNet.MODID, dist = Dist.CLIENT)
public final class HoroNetClient {
    public HoroNetClient(net.neoforged.bus.api.IEventBus modBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) ->
                event.register(io.github.horonet.terminal.HoroRegistry.MANAGER_MENU.get(),
                        io.github.horonet.client.ManagerScreen::new));
        io.github.horonet.client.me.MeClient.register(modBus);
        modBus.addListener(io.github.horonet.client.CableModel::onBake);
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.Item event) ->
                io.github.horonet.terminal.HoroRegistry.WIRES.forEach((color, item) -> event.register(
                        (stack, tint) -> tint == 0 ? 0xFF000000 | (color.getTextureDiffuseColor() & 0xFFFFFF) : -1,
                        item.get())));
    }
}
