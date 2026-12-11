package io.github.horonet.client.me;

import io.github.horonet.me.MeKey;
import io.github.horonet.me.MePayloads;
import io.github.horonet.me.MeTerminalMenu;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * JEI / EMI "+" on the crafting terminal: checks what storage + your inventory can cover (client estimate, the
 * server decides) and sends the 9 grid positions to the server.
 */
public final class MeRecipeFill {
    private MeRecipeFill() {}

    /** How many of this item the client believes are available (storage list + player inventory). */
    public static long available(MeTerminalMenu menu, MeKey key) {
        long n = menu.list.count(key);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            for (ItemStack s : mc.player.getInventory().items) {
                if (key.matches(s)) {
                    n += s.getCount();
                }
            }
        }
        return n;
    }

    /** For each of the 9 positions: can it be filled (true for empty positions)? */
    public static boolean[] coverage(MeTerminalMenu menu, List<List<ItemStack>> grid) {
        boolean[] ok = new boolean[9];
        Map<MeKey, Integer> used = new HashMap<>();
        for (int i = 0; i < 9; i++) {
            List<ItemStack> alts = i < grid.size() ? grid.get(i) : List.of();
            if (alts.isEmpty()) {
                ok[i] = true;
                continue;
            }
            for (ItemStack alt : alts) {
                MeKey k = MeKey.of(alt);
                if (k == null) {
                    continue;
                }
                int need = used.getOrDefault(k, 0) + 1;
                if (available(menu, k) >= need) {
                    used.put(k, need);
                    ok[i] = true;
                    break;
                }
            }
        }
        return ok;
    }

    /** Recipe inputs in grid order: a list of 9 keeps its positions, a shorter one fills positions in order. */
    public static List<List<ItemStack>> toGrid(List<List<ItemStack>> inputs, int width) {
        List<List<ItemStack>> grid = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            grid.add(List.of());
        }
        if (inputs.size() == 9 || width <= 0) {
            for (int i = 0; i < Math.min(9, inputs.size()); i++) {
                grid.set(i, cap(inputs.get(i)));
            }
        } else {
            for (int i = 0; i < inputs.size(); i++) {
                int r = i / width;
                int c = i % width;
                if (r < 3 && c < 3) {
                    grid.set(r * 3 + c, cap(inputs.get(i)));
                }
            }
        }
        return grid;
    }

    private static List<ItemStack> cap(List<ItemStack> alts) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : alts) {
            if (!s.isEmpty() && out.size() < MePayloads.Fill.MAX_ALTERNATIVES) {
                out.add(s.copyWithCount(1));
            }
        }
        return out;
    }

    /**
     * Pattern mode: a recipe viewer's "+" writes the recipe into the pattern draft (first alternative of each cell;
     * several alternatives switch "substitutes" on for crafting patterns). Nothing is sent to the server.
     */
    public static void fillDraft(MeTerminalMenu menu, List<List<ItemStack>> inputs, List<ItemStack> outputs,
                                 boolean processing) {
        List<ItemStack> in = new java.util.ArrayList<>();
        boolean alts = false;
        for (List<ItemStack> cell : inputs) {
            in.add(cell.isEmpty() ? ItemStack.EMPTY : cell.get(0));
            alts |= cell.size() > 1;
        }
        menu.draft.fill(in, outputs, processing);
        menu.draft.substitutes = !processing && alts;
    }

    public static void send(MeTerminalMenu menu, List<List<ItemStack>> grid, boolean max) {
        PacketDistributor.sendToServer(new MePayloads.Fill(menu.containerId, grid, max));
    }
}
