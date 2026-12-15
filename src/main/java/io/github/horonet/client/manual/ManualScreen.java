package io.github.horonet.client.manual;

import io.github.horonet.HoroNet;
import io.github.horonet.client.ScreenKeys;
import io.github.horonet.client.TextFit;
import io.github.horonet.terminal.HoroRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.lwjgl.glfw.GLFW;

/**
 * The HoroNet guide book: a two-page spread with a cover, contents and chapters that explain the network in plain
 * words (house numbers, a postman, a phone book), with live recipes, an animated coverage diagram and a colour key.
 * Text flows over the pages by itself, so any language fits.
 */
public class ManualScreen extends Screen {
    private static final int BW = 360;
    private static final int BH = 224;
    private static final int PAGE_W = 156;
    private static final int CONTENT_TOP = 16;
    private static final int CONTENT_H = BH - 46;
    private static final int INK = 0xFF3B2A1A;
    private static final int SOFT_INK = 0xFF6E5A44;
    private static final int PARCHMENT = 0xFFF4EBD3;
    private static final int GOLD = 0xFFB8862F;
    private static final ResourceLocation LOGO =
            ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, "textures/gui/logo.png");

    // ------------------------------------------------------------------ content model

    private interface Block {
        int height();

        void draw(GuiGraphics g, int x, int y, int mx, int my);
    }

    private record Chapter(String id, ItemStack icon, int color, String[] tokens) {
        Component title() {
            return Component.translatable("horonet.manual." + id + ".title");
        }
    }

    private static final class Page {
        @Nullable Chapter chapter;
        final List<Block> blocks = new ArrayList<>();
        int used;
    }

    private final List<Chapter> chapters = new ArrayList<>();
    private final List<Page> pages = new ArrayList<>();
    private final List<Integer> chapterPage = new ArrayList<>();
    @Nullable private final String startChapter;
    @Nullable private final Screen parent;

    private int spread;
    private int left;
    private int top;
    private float scale = 1f;
    private long openedAt;
    private long turnedAt;
    private int turnDir;
    @Nullable private ItemStack hoverStack;

    public ManualScreen(@Nullable String chapter, @Nullable Screen parent) {
        super(Component.translatable("item.horonet.manual"));
        this.startChapter = chapter;
        this.parent = parent;
        chapters.add(new Chapter("first", new ItemStack(HoroRegistry.ROUTER.get()), 0xFF3F8F5A,
                new String[] {"p1", "s1", "s2", "s3", "s4", "s5", "s6", "s7", "s8", "p2"}));
        chapters.add(new Chapter("cables", new ItemStack(HoroRegistry.CABLE.get()), 0xFF707070,
                new String[] {"p1", "p2", "p6", "p9", "p10", "p7", "p8", "p3", "p5", "p4", "p11", "p12", "recipe:cable", "recipe:wire_gray"}));
        chapters.add(new Chapter("cabinet", new ItemStack(HoroRegistry.CABINET.get()), 0xFF455A64,
                new String[] {"p1", "s1", "s2", "s3", "p2", "p3", "recipe:cabinet"}));
        chapters.add(new Chapter("switch", new ItemStack(HoroRegistry.SWITCH.get()), 0xFF2A8A8A,
                new String[] {"p1", "p2", "p3", "p4", "recipe:switch"}));
        chapters.add(new Chapter("router", new ItemStack(HoroRegistry.ROUTER.get()), GOLD,
                new String[] {"p1", "p2", "s1", "s2", "s3", "p3", "p4", "recipe:router"}));
        chapters.add(new Chapter("wifi", new ItemStack(HoroRegistry.ACCESS_POINT.get()), 0xFF8A5BB5,
                new String[] {"p1", "p2", "p3", "p4", "recipe:access_point", "recipe:repeater", "recipe:tablet"}));
        chapters.add(new Chapter("addresses", new ItemStack(Items.NAME_TAG), 0xFF2E7D32,
                new String[] {"p1", "p2", "p3", "p4"}));
        chapters.add(new Chapter("dhcp", new ItemStack(HoroRegistry.DHCP_SERVER.get()), 0xFF3F8F3F,
                new String[] {"p1", "s1", "s2", "s3", "p2", "p3", "recipe:dhcp_server"}));
        chapters.add(new Chapter("dns", new ItemStack(HoroRegistry.DNS_SERVER.get()), 0xFF3F6FB5,
                new String[] {"p1", "p2", "p3", "recipe:dns_server"}));
        chapters.add(new Chapter("acl", new ItemStack(Items.IRON_DOOR), 0xFF8B3030,
                new String[] {"p1", "p2", "p3", "p4"}));
        chapters.add(new Chapter("pc", new ItemStack(HoroRegistry.PC.get()), 0xFF5A5A8A,
                new String[] {"p1", "p2", "p3", "p4", "p5", "recipe:pc"}));
        chapters.add(new Chapter("storage", new ItemStack(HoroRegistry.STORAGE_INTERFACE.get()), 0xFF6B4A2B,
                new String[] {"p1", "p2", "p3", "p4", "recipe:storage_interface", "recipe:terminal"}));
        chapters.add(new Chapter("me", new ItemStack(io.github.horonet.me.MeRegistry.CONTROLLER.get()), 0xFF00838F,
                new String[] {"p1", "s1", "s2", "s3", "s4", "p2", "p3", "p4", "p5", "p6", "p7", "p8", "p9", "p10", "p11", "p12", "recipe:me_controller",
                        "recipe:me_drive", "recipe:storage_cell_1k", "recipe:me_terminal", "recipe:me_import_bus", "recipe:blank_pattern",
                        "recipe:me_pattern_provider", "recipe:me_assembler", "recipe:me_crafting_cpu_1k"}));
        chapters.add(new Chapter("sensors", new ItemStack(HoroRegistry.MOTION_SENSOR.get()), 0xFFB06A2A,
                new String[] {"p1", "p2", "p3", "p4", "p5", "recipe:motion_sensor"}));
        chapters.add(new Chapter("scenarios", new ItemStack(HoroRegistry.SCENARIO.get()), 0xFFB07000,
                new String[] {"p1", "p2", "p3", "p4", "recipe:relay", "recipe:activator", "recipe:scenario_controller"}));
        chapters.add(new Chapter("troubleshooting", new ItemStack(Items.SPYGLASS), 0xFF2A6A8A,
                new String[] {"p1", "q1", "q2", "q3", "q4", "q5", "q6", "q7", "q8"}));
        chapters.add(new Chapter("windows", new ItemStack(Items.CHEST), 0xFF5A5A8A, new String[] {"p1", "p2"}));
        chapters.add(new Chapter("faq", new ItemStack(Items.BOOK), 0xFF707070,
                new String[] {"q1", "q2", "q3", "q4", "q5", "q6"}));
    }

    /** Height of one contents row: 15 px, tighter when there are many chapters. */
    private int contentsRow() {
        return Math.max(10, Math.min(15, 160 / Math.max(1, chapters.size())));
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void init() {
        scale = Math.min(1f, Math.min((width - 8) / (float) BW, (height - 8) / (float) BH));
        left = (int) ((width / scale - BW) / 2);
        top = (int) ((height / scale - BH) / 2);
        if (pages.isEmpty()) {
            build();
            openedAt = System.currentTimeMillis();
            if (startChapter != null) {
                for (int i = 0; i < chapters.size(); i++) {
                    if (chapters.get(i).id.equals(startChapter)) {
                        spread = chapterPage.get(i) / 2;
                    }
                }
            }
        }
    }

    private int textWidth() {
        return PAGE_W - 22;
    }

    private void build() {
        pages.clear();
        chapterPage.clear();
        pages.add(new Page()); // 0: cover
        pages.add(new Page()); // 1: contents
        for (Chapter c : chapters) {
            Page p = new Page();
            p.chapter = c;
            pages.add(p);
            chapterPage.add(pages.size() - 1);
            add(p, header(c));
            for (String token : c.tokens) {
                for (Block b : blocks(c, token)) {
                    p = add(p, b);
                }
            }
        }
    }

    /** Puts a block on the page, or on a new page of the same chapter when it does not fit. */
    private Page add(Page p, Block b) {
        if (p.used + b.height() > CONTENT_H && !p.blocks.isEmpty()) {
            Page next = new Page();
            next.chapter = p.chapter;
            pages.add(next);
            p = next;
        }
        p.blocks.add(b);
        p.used += b.height();
        return p;
    }

    private List<Block> blocks(Chapter c, String token) {
        String key = "horonet.manual." + c.id + "." + token;
        List<Block> out = new ArrayList<>();
        if (token.startsWith("recipe:")) {
            out.add(recipe(ResourceLocation.fromNamespaceAndPath(HoroNet.MODID, token.substring(7))));
        } else if (token.equals("cov") || token.equals("cov2")) {
            out.add(coverage(token.equals("cov2")));
        } else if (token.equals("legend")) {
            out.add(legend());
        } else if (token.matches("s\\d")) {
            out.add(step(Integer.parseInt(token.substring(1)), Component.translatable(key)));
        } else {
            for (FormattedCharSequence line : font.split(Component.translatable(key), textWidth())) {
                out.add(line(line, INK));
            }
            out.add(gap(5));
        }
        return out;
    }

    // ------------------------------------------------------------------ blocks

    private Block gap(int h) {
        return new Block() {
            public int height() {
                return h;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
            }
        };
    }

    private Block line(FormattedCharSequence text, int color) {
        return new Block() {
            public int height() {
                return 10;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                g.drawString(font, text, x, y, color, false);
            }
        };
    }

    private Block header(Chapter c) {
        // long (translated) titles wrap next to the icon; the rule goes under the last line
        List<FormattedCharSequence> lines = font.split(c.title().copy().withStyle(s -> s.withBold(true)),
                textWidth() - 20);
        int textH = lines.size() * 10;
        int rule = Math.max(18, textH + 4);
        return new Block() {
            public int height() {
                return rule + 6;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                g.renderItem(c.icon, x, y);
                int ty = y + (lines.size() == 1 ? 4 : 0);
                for (int i = 0; i < lines.size(); i++) {
                    g.drawString(font, lines.get(i), x + 20, ty + i * 10, c.color, false);
                }
                g.fill(x, y + rule, x + textWidth(), y + rule + 1, (c.color & 0x00FFFFFF) | 0x90000000);
            }
        };
    }

    private Block step(int n, Component text) {
        List<FormattedCharSequence> lines = font.split(text, textWidth() - 16);
        int h = Math.max(14, lines.size() * 10 + 4);
        return new Block() {
            public int height() {
                return h;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                // a little gold medallion with the step number
                g.fill(x + 1, y, x + 11, y + 11, GOLD);
                g.fill(x, y + 1, x + 12, y + 10, GOLD);
                g.fill(x + 2, y + 1, x + 10, y + 2, 0xFFE8C46A);
                String s = String.valueOf(n);
                g.drawString(font, s, x + 6 - font.width(s) / 2, y + 2, 0xFFFFFFFF, false);
                for (int i = 0; i < lines.size(); i++) {
                    g.drawString(font, lines.get(i), x + 16, y + 1 + i * 10, INK, false);
                }
            }
        };
    }

    private Block recipe(ResourceLocation id) {
        return new Block() {
            public int height() {
                return 66;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level == null) {
                    return;
                }
                Optional<RecipeHolder<?>> holder = mc.level.getRecipeManager().byKey(id);
                TextFit.draw(g, font, Component.translatable("horonet.manual.recipe"), x, y, textWidth(), SOFT_INK, false);
                if (holder.isEmpty()) {
                    return;
                }
                Recipe<?> r = holder.get().value();
                int w = r instanceof ShapedRecipe sr ? sr.getWidth() : 3;
                List<Ingredient> ins = r.getIngredients();
                int gx = x + 8;
                int gy = y + 11;
                long tick = System.currentTimeMillis() / 1000;
                for (int i = 0; i < 9; i++) {
                    int sx = gx + (i % 3) * 18;
                    int sy = gy + (i / 3) * 18;
                    slot(g, sx, sy);
                }
                for (int i = 0; i < ins.size(); i++) {
                    ItemStack[] opts = ins.get(i).getItems();
                    if (opts.length == 0) {
                        continue;
                    }
                    ItemStack st = opts[(int) (tick % opts.length)]; // cycles through the accepted items
                    int sx = gx + (i % w) * 18;
                    int sy = gy + (i / w) * 18;
                    item(g, st, sx + 1, sy + 1, mx, my);
                }
                // arrow, gently pulsing, then the result
                int ax = gx + 60;
                int pulse = (int) (2 * Math.sin(System.currentTimeMillis() / 300.0));
                g.fill(ax + pulse, gy + 25, ax + 14 + pulse, gy + 27, SOFT_INK);
                g.fill(ax + 10 + pulse, gy + 22, ax + 12 + pulse, gy + 30, SOFT_INK);
                g.fill(ax + 12 + pulse, gy + 24, ax + 14 + pulse, gy + 28, SOFT_INK);
                slot(g, ax + 22, gy + 17);
                item(g, r.getResultItem(mc.level.registryAccess()), ax + 23, gy + 18, mx, my);
            }
        };
    }

    private void slot(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, 0xFF8B7355);
        g.fill(x + 1, y + 1, x + 18, y + 18, 0xFFFFF8E6);
        g.fill(x + 1, y + 1, x + 17, y + 17, 0xFFE8DCC0);
    }

    private void item(GuiGraphics g, ItemStack st, int x, int y, int mx, int my) {
        g.renderItem(st, x, y);
        if (mx >= x && my >= y && mx < x + 16 && my < y + 16) {
            hoverStack = st;
        }
    }

    /** The coverage diagram: router square, optionally a repeater square, devices, and a signal wave. */
    private Block coverage(boolean withRepeater) {
        List<FormattedCharSequence> caption = font.split(Component.translatable(withRepeater
                ? "horonet.manual.cov.repeater" : "horonet.manual.cov.router"), textWidth());
        return new Block() {
            public int height() {
                return 68 + caption.size() * 10 + 2;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                int s = 56;
                int rx = x + 8;
                int ry = y + 4;
                square(g, rx, ry, s, 0x5039B6D9, 0xFF2E86AB);
                if (withRepeater) {
                    square(g, rx + 44, ry + 8, 46, 0x40A07AD0, 0xFF7E57C2);
                }
                // devices: green with a number, yellow without, grey outside the coverage
                dot(g, rx + 10, ry + 12, 0xFF2E7D32);
                dot(g, rx + 40, ry + 40, 0xFF2E7D32);
                dot(g, rx + 12, ry + 42, 0xFFC9A100);
                dot(g, withRepeater ? rx + 78 : rx + 78, ry + 30, withRepeater ? 0xFF2E7D32 : 0xFF9E9E9E);
                // a signal wave from the router, over and over
                float t = (System.currentTimeMillis() % 1600) / 1600f;
                int r = (int) (4 + t * (s / 2f - 4));
                int a = (int) ((1 - t) * 200);
                int cx = rx + s / 2;
                int cy = ry + s / 2;
                g.renderOutline(cx - r, cy - r, 2 * r, 2 * r, (a << 24) | 0x2E86AB);
                g.pose().pushPose();
                g.pose().translate(cx - 6, cy - 6, 0);
                g.pose().scale(0.75f, 0.75f, 1f);
                g.renderItem(new ItemStack(HoroRegistry.ROUTER.get()), 0, 0);
                g.pose().popPose();
                if (withRepeater) {
                    g.pose().pushPose();
                    g.pose().translate(rx + 61, ry + 25, 0);
                    g.pose().scale(0.75f, 0.75f, 1f);
                    g.renderItem(new ItemStack(HoroRegistry.REPEATER.get()), 0, 0);
                    g.pose().popPose();
                }
                for (int i = 0; i < caption.size(); i++) {
                    g.drawString(font, caption.get(i), x, y + 66 + i * 10, SOFT_INK, false);
                }
            }
        };
    }

    private void square(GuiGraphics g, int x, int y, int s, int fill, int border) {
        g.fill(x, y, x + s, y + s, fill);
        g.renderOutline(x, y, s, s, border);
    }

    private void dot(GuiGraphics g, int x, int y, int color) {
        g.fill(x - 2, y - 2, x + 3, y + 3, 0xFF3B2A1A);
        g.fill(x - 1, y - 1, x + 2, y + 2, color);
    }

    private Block legend() {
        int[] colors = {0xFF59D9FF, 0xFFFF9E26, 0xFF59FF73, 0xFFFFE640, 0xFFFFFFFF};
        String[] keys = {"area", "nodes", "online", "offline", "aim"};
        List<List<FormattedCharSequence>> texts = new ArrayList<>();
        int total = 4;
        for (String k : keys) {
            List<FormattedCharSequence> l = font.split(Component.translatable("horonet.manual.legend." + k),
                    textWidth() - 15);
            texts.add(l);
            total += Math.max(13, l.size() * 10 + 3);
        }
        int height = total;
        return new Block() {
            public int height() {
                return height;
            }

            public void draw(GuiGraphics g, int x, int y, int mx, int my) {
                int yy = y;
                for (int i = 0; i < keys.length; i++) {
                    g.fill(x, yy, x + 10, yy + 10, 0xFF3B2A1A);
                    g.renderOutline(x + 1, yy + 1, 8, 8, colors[i]);
                    g.fill(x + 3, yy + 3, x + 7, yy + 7, (colors[i] & 0x00FFFFFF) | 0x60000000);
                    List<FormattedCharSequence> l = texts.get(i);
                    for (int j = 0; j < l.size(); j++) {
                        g.drawString(font, l.get(j), x + 15, yy + 1 + j * 10, INK, false);
                    }
                    yy += Math.max(13, l.size() * 10 + 3);
                }
            }
        };
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g, mouseX, mouseY, partial);
        hoverStack = null;
        int mx = (int) (mouseX / scale);
        int my = (int) (mouseY / scale);
        long now = System.currentTimeMillis();
        float open = Mth.clamp((now - openedAt) / 180f, 0f, 1f);
        float ease = 1f - (1f - open) * (1f - open);

        g.pose().pushPose();
        g.pose().scale(scale, scale, 1f);
        // the book grows in a little when it opens
        float s = 0.94f + 0.06f * ease;
        g.pose().translate(left + BW / 2f, top + BH / 2f, 0);
        g.pose().scale(s, s, 1f);
        g.pose().translate(-(left + BW / 2f), -(top + BH / 2f), 0);

        drawBook(g, now);
        drawPage(g, 2 * spread, left + 12, mx, my);
        drawPage(g, 2 * spread + 1, left + BW / 2 + 6, mx, my);
        drawTurn(g, now);
        drawNav(g, mx, my, now);
        if (open < 1f) {
            g.fill(left - 4, top - 4, left + BW + 4, top + BH + 4, ((int) ((1 - ease) * 255) << 24) | 0x101010);
        }
        g.pose().popPose();
        if (hoverStack != null && !hoverStack.isEmpty()) {
            g.renderTooltip(font, hoverStack, mouseX, mouseY);
        }
    }

    private void drawBook(GuiGraphics g, long now) {
        int x = left;
        int y = top;
        g.fill(x + 4, y + 5, x + BW + 4, y + BH + 5, 0x60000000); // shadow
        g.fill(x, y, x + BW, y + BH, 0xFF3E2A17); // cover edge
        g.fill(x + 2, y + 2, x + BW - 2, y + BH - 2, 0xFF6B4A2B); // cover
        // page stacks (a few lines at the outer edges look like paper thickness)
        for (int i = 0; i < 3; i++) {
            g.fill(x + 6 + i, y + 6 + i, x + BW / 2, y + BH - 6 + i - 2, i == 2 ? PARCHMENT : 0xFFD9C7A0);
            g.fill(x + BW / 2, y + 6 + i, x + BW - 6 - i, y + BH - 6 + i - 2, i == 2 ? PARCHMENT : 0xFFD9C7A0);
        }
        // spine shadow
        for (int i = 0; i < 8; i++) {
            int a = (int) (70 * (1 - i / 8f));
            g.fill(x + BW / 2 - 1 - i, y + 8, x + BW / 2 - i, y + BH - 8, a << 24);
            g.fill(x + BW / 2 + i, y + 8, x + BW / 2 + i + 1, y + BH - 8, a << 24);
        }
        // gold corners
        int[][] cs = {{x + 3, y + 3}, {x + BW - 7, y + 3}, {x + 3, y + BH - 7}, {x + BW - 7, y + BH - 7}};
        for (int[] c : cs) {
            g.fill(c[0], c[1], c[0] + 4, c[1] + 4, GOLD);
        }
        // ribbon in the colour of the chapter, swaying a little
        Chapter ch = pages.get(Math.min(pages.size() - 1, 2 * spread + 1)).chapter;
        if (ch == null) {
            ch = pages.get(Math.min(pages.size() - 1, 2 * spread)).chapter;
        }
        int color = ch != null ? ch.color : 0xFF8B3030;
        int sway = (int) Math.round(Math.sin(now / 700.0) * 1.2);
        int rx = x + BW - 24 + sway; // right of the text column, so it never covers words
        g.fill(rx, y + 2, rx + 7, y + 30, color);
        g.fill(rx, y + 30, rx + 3, y + 33, color);
        g.fill(rx + 4, y + 30, rx + 7, y + 33, color);
        g.fill(rx + 1, y + 2, rx + 2, y + 30, 0x30FFFFFF);
    }

    private void drawPage(GuiGraphics g, int index, int x, int mx, int my) {
        if (index >= pages.size()) {
            return;
        }
        if (index == 0) {
            drawCover(g, x);
        } else if (index == 1) {
            drawContents(g, x, mx, my);
        } else {
            int y = top + CONTENT_TOP;
            for (Block b : pages.get(index).blocks) { // pagination keeps every block inside CONTENT_H
                b.draw(g, x, y, mx, my);
                y += b.height();
            }
        }
        String n = String.valueOf(index + 1);
        g.drawString(font, n, x + PAGE_W / 2 - 8 - font.width(n) / 2, top + BH - 20, SOFT_INK, false);
    }

    private void drawCover(GuiGraphics g, int x) {
        int cx = x + (PAGE_W - 16) / 2;
        List<FormattedCharSequence> text = font.split(Component.translatable("horonet.manual.cover"), textWidth());
        List<FormattedCharSequence> hint = font.split(Component.translatable("horonet.manual.cover_hint"), textWidth());
        // logo, title and text share the page: a long translation makes the logo smaller instead of spilling over
        int bottom = top + CONTENT_TOP + CONTENT_H;
        int logo = 64;
        int logoY = top + 14;
        int over = top + 110 + text.size() * 10 + 6 + hint.size() * 10 - bottom;
        if (over > 0) {
            int shrink = Math.min(32, over);
            logo -= shrink;
            over -= shrink;
        }
        if (over > 0) {
            int lift = Math.min(8, over);
            logoY -= lift;
            over -= lift;
        }
        int titleY = logoY + logo + 8;
        float bob = (float) Math.sin(System.currentTimeMillis() / 900.0) * 1.5f;
        g.pose().pushPose();
        g.pose().translate(0, bob, 0);
        g.blit(LOGO, cx - logo / 2, logoY, logo, logo, 0, 0, 64, 64, 64, 64);
        g.pose().popPose();
        g.pose().pushPose();
        g.pose().translate(cx, titleY, 0);
        g.pose().scale(2f, 2f, 1f);
        Component t = Component.literal("HoroNet");
        g.drawString(font, t, -font.width(t) / 2, 0, 0xFF6B4A2B, false);
        g.pose().popPose();
        int y = titleY + 24;
        for (FormattedCharSequence l : text) {
            g.drawString(font, l, x + (textWidth() - font.width(l)) / 2, y, INK, false);
            y += 10;
        }
        y += 6;
        for (FormattedCharSequence l : hint) {
            if (y + 9 > bottom) {
                break; // the hint is optional; the page number stays readable
            }
            g.drawString(font, l, x + (textWidth() - font.width(l)) / 2, y, SOFT_INK, false);
            y += 10;
        }
    }

    private void drawFitted(GuiGraphics g, Component c, int x, int y, int w, int color, int mx, int my) {
        TextFit.drawShrunk(g, font, c, x, y, w, color, false, mx, my);
    }

    private void drawContents(GuiGraphics g, int x, int mx, int my) {
        g.drawString(font, Component.translatable("horonet.manual.contents").copy().withStyle(s -> s.withBold(true)),
                x, top + CONTENT_TOP, INK, false);
        g.fill(x, top + CONTENT_TOP + 11, x + textWidth(), top + CONTENT_TOP + 12, 0x903B2A1A);
        int row = contentsRow();
        float iconScale = (row - 1) / 16f;
        int textY = (row - 8) / 2;
        for (int i = 0; i < chapters.size(); i++) {
            Chapter c = chapters.get(i);
            int y = top + CONTENT_TOP + 16 + i * row;
            boolean hover = mx >= x - 2 && mx < x + textWidth() && my >= y - 1 && my < y + row - 1;
            if (hover) {
                g.fill(x - 2, y - 1, x + textWidth(), y + row - 1, (c.color & 0x00FFFFFF) | 0x30000000);
            }
            g.pose().pushPose();
            g.pose().translate(x + (hover ? 2 : 0), y - 1, 0);
            g.pose().scale(iconScale, iconScale, 1f);
            g.renderItem(c.icon, 0, 0);
            g.pose().popPose();
            String p = String.valueOf(chapterPage.get(i) + 1);
            g.drawString(font, p, x + textWidth() - font.width(p), y + textY, SOFT_INK, false);
            // the title gets the room up to the page number; long translations shrink a little, then clip
            int tx = x + row + 3 + (hover ? 2 : 0);
            int avail = x + textWidth() - font.width(p) - 4 - tx;
            drawFitted(g, c.title(), tx, y + textY, avail, hover ? c.color : INK, mx, my);
        }
    }

    /** Page turn: a soft fade of the new pages and a shadow sweeping across. */
    private void drawTurn(GuiGraphics g, long now) {
        float t = Mth.clamp((now - turnedAt) / 260f, 0f, 1f);
        if (t >= 1f) {
            return;
        }
        float e = 1f - (1f - t) * (1f - t);
        int a = (int) ((1 - e) * 230);
        g.fill(left + 9, top + 8, left + BW / 2 - 1, top + BH - 10, (a << 24) | (PARCHMENT & 0xFFFFFF));
        g.fill(left + BW / 2 + 1, top + 8, left + BW - 9, top + BH - 10, (a << 24) | (PARCHMENT & 0xFFFFFF));
        int sweep = (int) (turnDir > 0 ? left + BW - 10 - e * (BW - 20) : left + 10 + e * (BW - 20));
        for (int i = 0; i < 10; i++) {
            int sa = (int) ((1 - e) * 60 * (1 - i / 10f));
            g.fill(sweep - i * turnDir, top + 8, sweep - i * turnDir + 1, top + BH - 10, sa << 24);
        }
    }

    private int[] prevArrow() {
        return new int[] {left + 16, top + BH - 22, 14, 10};
    }

    private int[] nextArrow() {
        return new int[] {left + BW - 30, top + BH - 22, 14, 10};
    }

    private int[] homeButton() {
        return new int[] {left + BW / 2 - 5, top + BH - 14, 10, 10};
    }

    private static boolean in(int[] r, int mx, int my) {
        return mx >= r[0] && my >= r[1] && mx < r[0] + r[2] && my < r[1] + r[3];
    }

    private void drawNav(GuiGraphics g, int mx, int my, long now) {
        int bob = (int) Math.round(Math.sin(now / 250.0));
        if (spread > 0) {
            arrow(g, prevArrow(), -1, in(prevArrow(), mx, my) ? bob : 0, in(prevArrow(), mx, my));
        }
        if (2 * spread + 2 < pages.size()) {
            arrow(g, nextArrow(), 1, in(nextArrow(), mx, my) ? bob : 0, in(nextArrow(), mx, my));
        }
        if (spread > 0) {
            int[] h = homeButton();
            boolean hover = in(h, mx, my);
            g.fill(h[0], h[1] + 4, h[0] + 10, h[1] + 10, hover ? GOLD : 0xFFD9C7A0);
            g.fill(h[0] + 2, h[1] + 2, h[0] + 8, h[1] + 4, hover ? GOLD : 0xFFD9C7A0);
            g.fill(h[0] + 4, h[1], h[0] + 6, h[1] + 2, hover ? GOLD : 0xFFD9C7A0);
        }
    }

    private void arrow(GuiGraphics g, int[] r, int dir, int dx, boolean hover) {
        int color = hover ? GOLD : 0xFF8B7355;
        int x = r[0] + dx * dir;
        int y = r[1];
        for (int i = 0; i < 5; i++) {
            int len = 5 - i;
            if (dir > 0) {
                g.fill(x + 6 + i, y + i, x + 7 + i, y + 10 - i, color);
            } else {
                g.fill(x + 7 - i, y + i, x + 8 - i, y + 10 - i, color);
            }
        }
        if (dir > 0) {
            g.fill(x, y + 4, x + 7, y + 6, color);
        } else {
            g.fill(x + 7, y + 4, x + 14, y + 6, color);
        }
    }

    // ------------------------------------------------------------------ input

    private void turn(int newSpread) {
        int max = (pages.size() - 1) / 2;
        newSpread = Mth.clamp(newSpread, 0, max);
        if (newSpread == spread) {
            return;
        }
        turnDir = newSpread > spread ? 1 : -1;
        spread = newSpread;
        turnedAt = System.currentTimeMillis();
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1f));
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int mx = (int) (mouseX / scale);
        int my = (int) (mouseY / scale);
        if (button == 0) {
            if (spread > 0 && in(prevArrow(), mx, my)) {
                turn(spread - 1);
                return true;
            }
            if (in(nextArrow(), mx, my)) {
                turn(spread + 1);
                return true;
            }
            if (spread > 0 && in(homeButton(), mx, my)) {
                turn(0);
                return true;
            }
            if (spread == 0) {
                int x = left + BW / 2 + 6;
                int row = contentsRow();
                for (int i = 0; i < chapters.size(); i++) {
                    int y = top + CONTENT_TOP + 16 + i * row;
                    if (mx >= x - 2 && mx < x + textWidth() && my >= y - 1 && my < y + row - 1) {
                        turn(chapterPage.get(i) / 2);
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        turn(spread - (int) Math.signum(dy));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_RIGHT || key == GLFW.GLFW_KEY_PAGE_DOWN || key == GLFW.GLFW_KEY_D) {
            turn(spread + 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT || key == GLFW.GLFW_KEY_PAGE_UP || key == GLFW.GLFW_KEY_A) {
            turn(spread - 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            turn(0);
            return true;
        }
        if (ScreenKeys.closeOnInventoryKey(this, key, scan, false)) {
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
