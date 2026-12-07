package io.github.horonet.client.desktop;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/**
 * Command Prompt state and drawing: scroll-back buffer, prompt, input line with cursor and history. Text is drawn
 * on a fixed character grid so IOS / Windows tables line up. Kept per device while the game runs.
 */
final class Console {
    private static final int MAX_LINES = 1000;
    private static final int MAX_HISTORY = 50;
    static final int CELL_W = 6;
    static final int CELL_H = 10;
    private static final int BG = 0xFF0C0C0C;
    private static final int FG = 0xFFCCCCCC;
    private static final int ERR = 0xFFFF7070;
    private static final int LOG = 0xFF7FD7FF;
    private static final int INPUT = 0xFFFFFFFF;

    final List<String> lines = new ArrayList<>();
    String prompt = "";
    private final StringBuilder input = new StringBuilder();
    private int cursor;
    private final List<String> history = new ArrayList<>();
    private int histPos = -1;
    /** Rows scrolled up from the bottom. */
    private int scroll;
    boolean waiting;

    // layout of the last frame (for mouse)
    private int x0;
    private int y0;
    private int w;
    private int h;
    private float scale = 1f;
    private final List<String> rowSource = new ArrayList<>();

    void clear() {
        lines.clear();
        scroll = 0;
    }

    void append(List<String> out) {
        lines.addAll(out);
        while (lines.size() > MAX_LINES) {
            lines.remove(0);
        }
        scroll = 0;
    }

    boolean passwordPrompt() {
        return prompt.endsWith("Password:");
    }

    void setInput(String s) {
        input.setLength(0);
        input.append(s);
        cursor = input.length();
    }

    // ------------------------------------------------------------------ drawing

    private int cols() {
        return Math.max(20, (int) (w / (CELL_W * scale)));
    }

    private int rows() {
        return Math.max(3, (int) (h / (CELL_H * scale)));
    }

    /** Wraps a logical line into rows of the given width. */
    private static void wrap(String l, int cols, List<String> out, List<String> src) {
        if (l.isEmpty()) {
            out.add("");
            src.add(l);
            return;
        }
        for (int i = 0; i < l.length(); i += cols) {
            out.add(l.substring(i, Math.min(l.length(), i + cols)));
            src.add(l);
        }
    }

    void render(GuiGraphics g, Font font, int x, int y, int width, int height) {
        x0 = x;
        y0 = y;
        w = width;
        h = height;
        // ~96 columns when there is room, never smaller than 0.6
        scale = Math.max(0.6f, Math.min(1f, width / (CELL_W * 96f)));
        g.fill(x - 2, y - 2, x + width + 2, y + height + 2, BG);
        int cols = cols();
        int rows = rows();
        List<String> vis = new ArrayList<>();
        rowSource.clear();
        for (String l : lines) {
            wrap(l, cols, vis, rowSource);
        }
        String shownInput = passwordPrompt() ? "*".repeat(input.length()) : input.toString();
        String inputLine = waiting ? "" : prompt + shownInput;
        int inputStart = vis.size();
        wrap(inputLine, cols, vis, rowSource);
        int maxScroll = Math.max(0, vis.size() - rows);
        scroll = Math.min(scroll, maxScroll);
        int first = Math.max(0, vis.size() - rows - scroll);
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1f);
        for (int r = 0; r < rows && first + r < vis.size(); r++) {
            String row = vis.get(first + r);
            String src = rowSource.get(first + r);
            int color = first + r >= inputStart ? INPUT : src.startsWith("%") && !src.startsWith("%LINK")
                    && !src.startsWith("%LINEPROTO") && !src.startsWith("%SYS") ? ERR
                    : src.startsWith("%") || src.startsWith("*") && src.contains(": %") ? LOG : FG;
            drawGrid(g, font, row, 0, r * CELL_H, color);
        }
        // cursor
        if (!waiting && scroll == 0 && System.currentTimeMillis() / 500 % 2 == 0) {
            int pos = prompt.length() + (passwordPrompt() ? cursor : cursor);
            int row = inputStart + pos / cols - first;
            int col = pos % cols;
            if (row >= 0 && row < rows) {
                g.fill(col * CELL_W, row * CELL_H + 8, col * CELL_W + CELL_W - 1, row * CELL_H + 9, INPUT);
            }
        }
        g.pose().popPose();
        if (maxScroll > 0) {
            int barH = Math.max(8, height * rows / Math.max(rows, vis.size()));
            int barY = y + (int) ((height - barH) * (1 - scroll / (float) maxScroll));
            g.fill(x + width, barY, x + width + 2, barY + barH, 0xFF606060);
        }
    }

    private static void drawGrid(GuiGraphics g, Font font, String s, int x, int y, int color) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != ' ') {
                String t = String.valueOf(ch);
                int cw = font.width(t);
                g.drawString(font, t, x + i * CELL_W + Math.max(0, (CELL_W - 1 - cw) / 2), y, color, false);
            }
        }
    }

    // ------------------------------------------------------------------ input

    boolean mouseScrolled(double dy) {
        scroll = Math.max(0, scroll + (dy > 0 ? 3 : -3));
        return true;
    }

    boolean inside(double mx, double my) {
        return mx >= x0 && mx < x0 + w && my >= y0 && my < y0 + h;
    }

    /** Right-click copies the logical line under the mouse. Returns the copied text or null. */
    String lineAt(double mx, double my) {
        int rows = rows();
        int row = (int) ((my - y0) / (CELL_H * scale));
        int total = rowSource.size();
        int first = Math.max(0, total - rows - scroll);
        int i = first + row;
        return i >= 0 && i < total ? rowSource.get(i) : null;
    }

    /**
     * Handles a key; send receives a finished line. Returns true when consumed (always, except Escape).
     */
    boolean keyPressed(int key, Consumer<String> send) {
        Minecraft mc = Minecraft.getInstance();
        boolean ctrl = Screen.hasControlDown();
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> {
                return false;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (waiting) {
                    return true;
                }
                String line = input.toString();
                boolean pw = passwordPrompt();
                lines.add(prompt + (pw ? "" : line));
                if (!pw && !line.isBlank()) {
                    history.remove(line);
                    history.add(line);
                    while (history.size() > MAX_HISTORY) {
                        history.remove(0);
                    }
                }
                histPos = -1;
                setInput("");
                scroll = 0;
                send.accept(line);
                if (!pw && line.endsWith("?")) {
                    setInput(line.substring(0, line.length() - 1)); // IOS re-types the line after help
                }
                return true;
            }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (cursor > 0) {
                    input.deleteCharAt(--cursor);
                }
            }
            case GLFW.GLFW_KEY_DELETE -> {
                if (cursor < input.length()) {
                    input.deleteCharAt(cursor);
                }
            }
            case GLFW.GLFW_KEY_LEFT -> cursor = Math.max(0, cursor - 1);
            case GLFW.GLFW_KEY_RIGHT -> cursor = Math.min(input.length(), cursor + 1);
            case GLFW.GLFW_KEY_HOME -> cursor = 0;
            case GLFW.GLFW_KEY_END -> cursor = input.length();
            case GLFW.GLFW_KEY_UP -> {
                if (!history.isEmpty() && !passwordPrompt()) {
                    histPos = histPos < 0 ? history.size() - 1 : Math.max(0, histPos - 1);
                    setInput(history.get(histPos));
                }
            }
            case GLFW.GLFW_KEY_DOWN -> {
                if (histPos >= 0) {
                    histPos++;
                    if (histPos >= history.size()) {
                        histPos = -1;
                        setInput("");
                    } else {
                        setInput(history.get(histPos));
                    }
                }
            }
            case GLFW.GLFW_KEY_PAGE_UP -> scroll += rows() - 1;
            case GLFW.GLFW_KEY_PAGE_DOWN -> scroll = Math.max(0, scroll - rows() + 1);
            case GLFW.GLFW_KEY_L -> {
                if (ctrl) {
                    clear();
                }
            }
            case GLFW.GLFW_KEY_V -> {
                if (ctrl) {
                    String clip = mc.keyboardHandler.getClipboard().replace("\r", "").replace('\n', ' ');
                    for (char ch : clip.toCharArray()) {
                        type(ch);
                    }
                }
            }
            case GLFW.GLFW_KEY_C -> {
                if (ctrl && Screen.hasShiftDown()) {
                    mc.keyboardHandler.setClipboard(String.join("\n", lines));
                } else if (ctrl) {
                    setInput(""); // ^C
                }
            }
            case GLFW.GLFW_KEY_U -> {
                if (ctrl) {
                    setInput("");
                }
            }
            default -> { }
        }
        return true;
    }

    void type(char ch) {
        if (ch >= 32 && ch != 127 && ch != '§' && input.length() < 250) {
            input.insert(cursor++, ch);
            histPos = -1;
        }
    }
}
