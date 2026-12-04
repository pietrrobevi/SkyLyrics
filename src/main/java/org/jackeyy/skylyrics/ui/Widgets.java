package org.jackeyy.skylyrics.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** The menu's widget set. */
public final class Widgets {
    private Widgets() {}

    public static final int KEY_ESC = 256, KEY_ENTER = 257, KEY_TAB = 258, KEY_BACKSPACE = 259, KEY_DELETE = 261,
            KEY_RIGHT = 262, KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265, KEY_HOME = 268, KEY_END = 269,
            KEY_A = 65, KEY_C = 67, KEY_V = 86, MOD_CTRL = 2, MOD_SUPER = 8;

    // ---------------------------------------------------------------- Label
    public static final class Label extends Widget {
        final Supplier<String> text;
        final IntSupplier color;
        boolean center;

        public Label(int x, int y, int w, Supplier<String> text, int color) { this(x, y, w, text, () -> color); }
        public Label(int x, int y, int w, Supplier<String> text, IntSupplier color) {
            super(x, y, w, 10);
            this.text = text; this.color = color;
        }
        public Label centered() { center = true; return this; }

        @Override public void render(Painter p, int mx, int my, long now) {
            String s = p.ellipsize(text.get(), w);
            if (center) p.centered(s, x + w / 2, y + 1, color.getAsInt()); else p.text(s, x, y + 1, color.getAsInt());
        }
    }

    /** Multi-line wrapped text. */
    public static final class Paragraph extends Widget {
        final Supplier<String> text;
        final int color;
        public Paragraph(int x, int y, int w, int h, Supplier<String> text, int color) { super(x, y, w, h); this.text = text; this.color = color; }

        @Override public void render(Painter p, int mx, int my, long now) {
            int yy = y;
            for (String para : text.get().split("\n")) {
                StringBuilder line = new StringBuilder();
                for (String word : para.split(" ")) {
                    String t = line.length() == 0 ? word : line + " " + word;
                    if (p.textWidth(t) > w && line.length() > 0) {
                        p.text(line.toString(), x, yy, color);
                        yy += 10;
                        line.setLength(0);
                        line.append(word);
                    } else { line.setLength(0); line.append(t); }
                }
                p.text(line.toString(), x, yy, color);
                yy += 10;
                if (yy > y + h) break;
            }
        }
    }

    // ---------------------------------------------------------------- Button
    public static class Button extends Widget {
        final Supplier<String> label;
        final Runnable action;
        BooleanSupplier highlight = () -> false;
        int textColor = Theme.TEXT;

        public Button(int x, int y, int w, int h, String label, Runnable action) { this(x, y, w, h, () -> label, action); }
        public Button(int x, int y, int w, int h, Supplier<String> label, Runnable action) { super(x, y, w, h); this.label = label; this.action = action; }

        public Button highlight(BooleanSupplier b) { highlight = b; return this; }
        @Override public Button enableIf(BooleanSupplier b) { super.enableIf(b); return this; }
        @Override public Button showIf(BooleanSupplier b) { super.showIf(b); return this; }
        @Override public Button tip(String t) { super.tip(t); return this; }
        @Override public Button tip(Supplier<String> t) { super.tip(t); return this; }
        public Button color(int c) { textColor = c; return this; }
        public String labelText() { return label.get(); }

        @Override public void render(Painter p, int mx, int my, long now) {
            boolean en = isEnabled();
            boolean hov = en && contains(mx, my);
            boolean hi = highlight.getAsBoolean();
            int bg = !en ? Theme.BUTTON_DISABLED : hi ? Theme.ACCENT_DARK : hov ? Theme.BUTTON_HOVER : Theme.BUTTON;
            p.fill(x, y, x + w, y + h, bg);
            if (hi) p.fill(x, y + h - 1, x + w, y + h, Theme.ACCENT);
            else if (hov) p.outline(x, y, x + w, y + h, 0x40FFFFFF);
            String s = p.ellipsize(label.get(), w - 4);
            p.centered(s, x + w / 2, y + (h - 8) / 2, en ? textColor : Theme.FAINT);
        }

        @Override public boolean mouseDown(double mx, double my, int button) {
            if (button != 0 || !contains(mx, my)) return false;
            if (isEnabled()) action.run();
            return true;
        }
    }

    // ---------------------------------------------------------------- Toggle
    public static final class Toggle extends Widget {
        final String label;
        final BooleanSupplier get;
        final Consumer<Boolean> set;

        public Toggle(int x, int y, int w, String label, BooleanSupplier get, Consumer<Boolean> set) {
            super(x, y, w, 14);
            this.label = label; this.get = get; this.set = set;
        }

        @Override public void render(Painter p, int mx, int my, long now) {
            boolean on = get.getAsBoolean();
            boolean en = isEnabled();
            int bx = x + w - 22;
            p.fill(bx, y + 2, bx + 20, y + 12, on ? (en ? Theme.ACCENT : Theme.ACCENT_DARK) : Theme.FIELD);
            p.outline(bx, y + 2, bx + 20, y + 12, Theme.PANEL_EDGE);
            int kx = on ? bx + 11 : bx + 1;
            p.fill(kx, y + 3, kx + 8, y + 11, en ? 0xFFFFFFFF : Theme.FAINT);
            p.text(p.ellipsize(label, w - 26), x, y + 3, en ? (contains(mx, my) ? 0xFFFFFFFF : Theme.TEXT) : Theme.FAINT);
        }

        @Override public boolean mouseDown(double mx, double my, int button) {
            if (button != 0 || !contains(mx, my)) return false;
            if (isEnabled()) set.accept(!get.getAsBoolean());
            return true;
        }
        public boolean value() { return get.getAsBoolean(); }
    }

    // ---------------------------------------------------------------- Slider
    public static final class Slider extends Widget {
        final String label;
        final int min, max, step;
        final IntSupplier get;
        final IntConsumer set;
        final IntFunction<String> fmt;
        boolean dragging;

        public Slider(int x, int y, int w, String label, int min, int max, int step, IntSupplier get, IntConsumer set, IntFunction<String> fmt) {
            super(x, y, w, 20);
            this.label = label; this.min = min; this.max = max; this.step = Math.max(1, step);
            this.get = get; this.set = set; this.fmt = fmt == null ? String::valueOf : fmt;
        }

        int trackX0() { return x; }
        int trackX1() { return x + w; }

        @Override public void render(Painter p, int mx, int my, long now) {
            int v = get.getAsInt();
            boolean en = isEnabled();
            p.text(label, x, y, en ? Theme.DIM : Theme.FAINT);
            String vs = fmt.apply(v);
            p.text(vs, x + w - p.textWidth(vs), y, en ? Theme.TEXT : Theme.FAINT);
            int ty = y + 13;
            p.fill(trackX0(), ty, trackX1(), ty + 3, Theme.FIELD);
            double f = (v - min) / (double) Math.max(1, max - min);
            int kx = trackX0() + (int) Math.round(f * (w - 6));
            p.fill(trackX0(), ty, kx + 3, ty + 3, en ? Theme.ACCENT_DARK : Theme.BUTTON_DISABLED);
            boolean hov = en && (dragging || contains(mx, my));
            p.fill(kx, ty - 3, kx + 6, ty + 6, hov ? 0xFFFFFFFF : (en ? Theme.ACCENT : Theme.FAINT));
        }

        void setFromMouse(double mx) {
            double f = Math.max(0, Math.min(1, (mx - trackX0() - 3) / (double) Math.max(1, w - 6)));
            int raw = (int) Math.round(min + f * (max - min));
            int v = Math.round((raw - min) / (float) step) * step + min;
            v = Math.max(min, Math.min(max, v));
            if (v != get.getAsInt()) set.accept(v);
        }

        @Override public boolean mouseDown(double mx, double my, int button) {
            if (button != 0 || !contains(mx, my) || !isEnabled()) return false;
            dragging = true;
            setFromMouse(mx);
            return true;
        }
        @Override public boolean mouseDrag(double mx, double my, int button) {
            if (!dragging) return false;
            setFromMouse(mx);
            return true;
        }
        @Override public boolean mouseUp(double mx, double my, int button) {
            boolean was = dragging;
            dragging = false;
            return was;
        }
        @Override public boolean scroll(double mx, double my, double amount) {
            if (!contains(mx, my) || !isEnabled()) return false;
            int v = Math.max(min, Math.min(max, get.getAsInt() + (amount > 0 ? step : -step)));
            set.accept(v);
            return true;
        }
    }

    // ---------------------------------------------------------------- Cycle (enum picker)
    public static final class Cycle<E> extends Widget {
        final String label;
        final E[] values;
        final Supplier<E> get;
        final Consumer<E> set;
        final java.util.function.Function<E, String> name;

        public Cycle(int x, int y, int w, String label, E[] values, Supplier<E> get, Consumer<E> set, java.util.function.Function<E, String> name) {
            super(x, y, w, 16);
            this.label = label; this.values = values; this.get = get; this.set = set; this.name = name;
        }

        @Override public void render(Painter p, int mx, int my, long now) {
            boolean en = isEnabled();
            boolean hov = en && contains(mx, my);
            int lw = Math.min(p.textWidth(label) + 6, w / 2);
            p.text(p.ellipsize(label, lw - 4), x, y + 4, en ? Theme.DIM : Theme.FAINT);
            int bx = x + lw;
            p.fill(bx, y, x + w, y + h, hov ? Theme.BUTTON_HOVER : Theme.BUTTON);
            String v = "< " + name.apply(get.get()) + " >";
            p.centered(p.ellipsize(v, x + w - bx - 4), (bx + x + w) / 2, y + 4, en ? Theme.TEXT : Theme.FAINT);
        }

        @Override public boolean mouseDown(double mx, double my, int button) {
            if (!contains(mx, my)) return false;
            if (!isEnabled()) return true;
            int i = 0;
            E cur = get.get();
            for (int k = 0; k < values.length; k++) if (values[k] == cur) i = k;
            int bx = x + w / 2;
            boolean back = button == 1 || (button == 0 && mx < bx + (x + w - bx) / 4 && mx >= bx);
            i = back ? (i - 1 + values.length) % values.length : (i + 1) % values.length;
            set.accept(values[i]);
            return true;
        }

        @Override public boolean scroll(double mx, double my, double amount) {
            if (!contains(mx, my) || !isEnabled()) return false;
            mouseDown(mx, my, amount > 0 ? 1 : 0);
            return true;
        }
    }

    // ---------------------------------------------------------------- TextField
    public static final class TextField extends Widget {
        final String placeholder;
        final Supplier<String> get;
        final Consumer<String> set;
        Runnable onEnter = () -> { };
        boolean focus;
        int cursor = -1;
        int maxLen = 200;
        boolean secret;
        public Supplier<String> clipboard = () -> "";

        public TextField(int x, int y, int w, String placeholder, Supplier<String> get, Consumer<String> set) {
            super(x, y, w, 16);
            this.placeholder = placeholder; this.get = get; this.set = set;
        }
        public TextField onEnter(Runnable r) { onEnter = r; return this; }
        public TextField maxLen(int n) { maxLen = n; return this; }
        public TextField secret() { secret = true; return this; }

        String value() { String v = get.get(); return v == null ? "" : v; }

        @Override public void render(Painter p, int mx, int my, long now) {
            p.fill(x, y, x + w, y + h, Theme.FIELD);
            p.outline(x, y, x + w, y + h, focus ? Theme.ACCENT : (contains(mx, my) ? 0xFF3A4560 : Theme.PANEL_EDGE));
            String v = value();
            String shown = secret && !focus && !v.isEmpty() ? "•".repeat(Math.min(v.length(), 24)) : v;
            if (shown.isEmpty() && !focus) {
                p.text(p.ellipsize(placeholder, w - 8), x + 4, y + 4, Theme.FAINT);
                return;
            }
            int c = cursor < 0 ? v.length() : Math.min(cursor, v.length());
            // scroll so the cursor is visible
            int start = 0;
            while (start < c && p.textWidth(shown.substring(start, Math.min(c, shown.length()))) > w - 10) start++;
            String vis = shown.substring(Math.min(start, shown.length()));
            p.text(p.ellipsize(vis, w - 8), x + 4, y + 4, Theme.TEXT);
            if (focus && (now / 500) % 2 == 0) {
                int cx = x + 4 + p.textWidth(shown.substring(Math.min(start, shown.length()), Math.min(c, shown.length())));
                p.fill(cx, y + 3, cx + 1, y + 13, 0xFFFFFFFF);
            }
        }

        @Override public boolean mouseDown(double mx, double my, int button) {
            boolean in = contains(mx, my);
            focus = in && isEnabled();
            if (focus) cursor = value().length();
            return in;
        }
        @Override public boolean focused() { return focus; }
        @Override public void unfocus() { focus = false; }

        @Override public boolean key(int key, int mods) {
            if (!focus) return false;
            String v = value();
            int c = cursor < 0 ? v.length() : Math.min(cursor, v.length());
            boolean ctrl = (mods & (MOD_CTRL | MOD_SUPER)) != 0;
            switch (key) {
                case KEY_BACKSPACE -> { if (c > 0) { set.accept(v.substring(0, c - 1) + v.substring(c)); cursor = c - 1; } }
                case KEY_DELETE -> { if (c < v.length()) set.accept(v.substring(0, c) + v.substring(c + 1)); }
                case KEY_LEFT -> cursor = Math.max(0, c - 1);
                case KEY_RIGHT -> cursor = Math.min(v.length(), c + 1);
                case KEY_HOME -> cursor = 0;
                case KEY_END -> cursor = v.length();
                case KEY_ENTER -> { onEnter.run(); }
                case KEY_ESC -> { focus = false; return true; }
                case KEY_TAB -> { focus = false; return true; }
                default -> {
                    if (ctrl && key == KEY_V) { chars(clipboard.get()); return true; }
                    if (ctrl && key == KEY_A) { cursor = v.length(); return true; }
                    if (ctrl && key == KEY_C) return true;
                    return key != KEY_ESC; // swallow other keys so they don't trigger game binds
                }
            }
            return true;
        }

        @Override public boolean chars(String s) {
            if (!focus || s == null || s.isEmpty()) return false;
            String clean = s.replaceAll("[\\r\\n\\t]", " ").replaceAll("\\p{Cntrl}", "");
            String v = value();
            int c = cursor < 0 ? v.length() : Math.min(cursor, v.length());
            String nv = v.substring(0, c) + clean + v.substring(c);
            if (nv.length() > maxLen) nv = nv.substring(0, maxLen);
            set.accept(nv);
            cursor = Math.min(nv.length(), c + clean.length());
            return true;
        }
    }

    // ---------------------------------------------------------------- SeekBar
    public static final class SeekBar extends Widget {
        final LongSupplier pos, dur;
        final java.util.function.LongConsumer seek;
        boolean dragging;
        long dragPos = -1;

        public SeekBar(int x, int y, int w, LongSupplier pos, LongSupplier dur, java.util.function.LongConsumer seek) {
            super(x, y, w, 18);
            this.pos = pos; this.dur = dur; this.seek = seek;
        }

        public static String time(long ms) {
            long s = Math.max(0, ms) / 1000;
            return (s / 60) + ":" + String.format("%02d", s % 60);
        }

        @Override public void render(Painter p, int mx, int my, long now) {
            long d = Math.max(1, dur.getAsLong());
            long v = dragging && dragPos >= 0 ? dragPos : pos.getAsLong();
            String l = time(v), r = dur.getAsLong() > 0 ? time(d) : "--:--";
            int lw = 30;
            p.text(l, x, y + 5, Theme.DIM);
            p.text(r, x + w - p.textWidth(r), y + 5, Theme.DIM);
            int tx0 = x + lw, tx1 = x + w - lw;
            int ty = y + 7;
            boolean en = isEnabled();
            p.fill(tx0, ty, tx1, ty + 4, Theme.FIELD);
            double f = Math.max(0, Math.min(1, v / (double) d));
            int kx = tx0 + (int) Math.round(f * (tx1 - tx0));
            p.fill(tx0, ty, kx, ty + 4, en ? Theme.ACCENT : Theme.FAINT);
            if (en) p.fill(kx - 3, ty - 3, kx + 3, ty + 7, (dragging || contains(mx, my)) ? 0xFFFFFFFF : Theme.ACCENT);
        }

        long at(double mx) {
            int tx0 = x + 30, tx1 = x + w - 30;
            double f = Math.max(0, Math.min(1, (mx - tx0) / Math.max(1.0, tx1 - tx0)));
            return Math.round(f * Math.max(0, dur.getAsLong()));
        }

        @Override public boolean mouseDown(double mx, double my, int b) {
            if (b != 0 || !contains(mx, my) || !isEnabled() || dur.getAsLong() <= 0) return contains(mx, my);
            dragging = true; dragPos = at(mx);
            return true;
        }
        @Override public boolean mouseDrag(double mx, double my, int b) {
            if (!dragging) return false;
            dragPos = at(mx);
            return true;
        }
        @Override public boolean mouseUp(double mx, double my, int b) {
            if (!dragging) return false;
            dragging = false;
            seek.accept(at(mx));
            dragPos = -1;
            return true;
        }
    }

    // ---------------------------------------------------------------- Swatch
    public static final class Swatch extends Widget {
        final IntSupplier color;
        final BooleanSupplier selected;
        final Runnable onClick;
        final String name;
        public Swatch(int x, int y, int size, String name, IntSupplier color, BooleanSupplier selected, Runnable onClick) {
            super(x, y, size, size);
            this.name = name; this.color = color; this.selected = selected; this.onClick = onClick;
            tip(name);
        }
        @Override public void render(Painter p, int mx, int my, long now) {
            p.fill(x, y, x + w, y + h, 0xFF000000 | color.getAsInt());
            p.outline(x - 1, y - 1, x + w + 1, y + h + 1, selected.getAsBoolean() ? 0xFFFFFFFF : (contains(mx, my) ? Theme.ACCENT : Theme.PANEL_EDGE));
        }
        @Override public boolean mouseDown(double mx, double my, int b) {
            if (!contains(mx, my)) return false;
            onClick.run();
            return true;
        }
    }

    // ---------------------------------------------------------------- ListView
    public interface RowRenderer<T> {
        void render(Painter p, T item, int x, int y, int w, int h, boolean hover, int mx, int my);
        /** Click inside a row; return true if handled. */
        boolean click(T item, int x, int y, int w, int h, double mx, double my, int button);
    }

    public static final class ListView<T> extends Widget {
        final Supplier<List<T>> items;
        final RowRenderer<T> rows;
        final int rowH;
        Supplier<String> empty = () -> "Nothing here";
        double scroll;

        public ListView(int x, int y, int w, int h, int rowH, Supplier<List<T>> items, RowRenderer<T> rows) {
            super(x, y, w, h);
            this.rowH = rowH; this.items = items; this.rows = rows;
        }
        public ListView<T> empty(Supplier<String> s) { empty = s; return this; }

        int maxScroll() { return Math.max(0, items.get().size() * rowH - h); }

        @Override public void render(Painter p, int mx, int my, long now) {
            List<T> list = items.get();
            p.fill(x, y, x + w, y + h, 0x40000000);
            if (list.isEmpty()) {
                // small windows: the hint must never spill out of the list box
                p.pushClip(x, y, x + w, y + h);
                int yy = y + Math.min(6, Math.max(1, (h - 9) / 2));
                for (String l : empty.get().split("\n")) {
                    if (yy + 9 > y + h) break;
                    p.text(p.ellipsize(l, w - 8), x + 4, yy, Theme.DIM);
                    yy += 10;
                }
                p.popClip();
                return;
            }
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            p.pushClip(x, y, x + w, y + h);
            int first = (int) (scroll / rowH);
            for (int i = first; i < list.size(); i++) {
                int ry = y + i * rowH - (int) scroll;
                if (ry > y + h) break;
                boolean hov = mx >= x && mx < x + w - 4 && my >= Math.max(ry, y) && my < Math.min(ry + rowH, y + h);
                if (i % 2 == 1) p.fill(x, ry, x + w - 4, ry + rowH, Theme.ROW_ALT);
                if (hov) p.fill(x, ry, x + w - 4, ry + rowH, 0x18FFFFFF);
                rows.render(p, list.get(i), x, ry, w - 4, rowH, hov, mx, my);
            }
            p.popClip();
            if (maxScroll() > 0) {
                int barH = Math.max(12, h * h / (list.size() * rowH));
                int by = y + (int) ((h - barH) * (scroll / maxScroll()));
                p.fill(x + w - 3, by, x + w - 1, by + barH, Theme.FAINT);
            }
        }

        @Override public boolean mouseDown(double mx, double my, int b) {
            if (!contains(mx, my)) return false;
            List<T> list = items.get();
            int i = (int) ((my - y + scroll) / rowH);
            if (i >= 0 && i < list.size()) {
                int ry = y + i * rowH - (int) scroll;
                rows.click(list.get(i), x, ry, w - 4, rowH, mx, my, b);
            }
            return true;
        }

        @Override public boolean scroll(double mx, double my, double amount) {
            if (!contains(mx, my)) return false;
            scroll = Math.max(0, Math.min(maxScroll(), scroll - amount * rowH));
            return true;
        }
    }

    // ---------------------------------------------------------------- Custom drawing
    public static final class Canvas extends Widget {
        public interface Draw { void draw(Painter p, int x, int y, int w, int h, int mx, int my, long now); }
        final Draw draw;
        public Canvas(int x, int y, int w, int h, Draw draw) { super(x, y, w, h); this.draw = draw; }
        @Override public void render(Painter p, int mx, int my, long now) { draw.draw(p, x, y, w, h, mx, my, now); }
    }

    // ---------------------------------------------------------------- Container with optional scrolling
    public static class Group extends Widget {
        public final List<Widget> children = new ArrayList<>();
        public boolean scrollable;
        public int contentH;
        double scroll;

        public Group(int x, int y, int w, int h) { super(x, y, w, h); }

        public <W extends Widget> W add(W wd) { children.add(wd); contentH = Math.max(contentH, wd.y + wd.h - y + 4); return wd; }

        int maxScroll() { return scrollable ? Math.max(0, contentH - h) : 0; }
        public double scrollOffset() { return scroll; }

        @Override public void render(Painter p, int mx, int my, long now) {
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            int off = (int) scroll;
            if (scrollable) p.pushClip(x, y, x + w, y + h);
            boolean inside = contains(mx, my);
            for (Widget c : children) {
                if (!c.isVisible()) continue;
                c.moveBy(0, -off);
                if (c.y + c.h >= y && c.y <= y + h || !scrollable) c.render(p, inside ? mx : -9999, inside ? my : -9999, now);
                c.moveBy(0, off);
            }
            if (scrollable) {
                p.popClip();
                if (maxScroll() > 0) {
                    int barH = Math.max(14, h * h / contentH);
                    int by = y + (int) ((h - barH) * (scroll / maxScroll()));
                    p.fill(x + w - 3, by, x + w - 1, by + barH, Theme.FAINT);
                }
            }
        }

        private interface Hit { boolean go(Widget c); }

        private boolean dispatch(double mx, double my, Hit h) {
            int off = (int) scroll;
            for (int i = children.size() - 1; i >= 0; i--) {
                Widget c = children.get(i);
                if (!c.isVisible()) continue;
                c.moveBy(0, -off);
                boolean r;
                try { r = h.go(c); } finally { c.moveBy(0, off); }
                if (r) return true;
            }
            return false;
        }

        @Override public boolean mouseDown(double mx, double my, int b) {
            if (!contains(mx, my)) { for (Widget c : children) c.unfocus(); return false; }
            for (Widget c : children) if (c.focused() && !hitAfterScroll(c, mx, my)) c.unfocus();
            return dispatch(mx, my, c -> c.mouseDown(mx, my, b));
        }
        private boolean hitAfterScroll(Widget c, double mx, double my) {
            int off = (int) scroll;
            return mx >= c.x && mx < c.x + c.w && my >= c.y - off && my < c.y - off + c.h;
        }
        @Override public boolean mouseDrag(double mx, double my, int b) { return dispatch(mx, my, c -> c.mouseDrag(mx, my, b)); }
        @Override public boolean mouseUp(double mx, double my, int b) {
            boolean any = false;
            int off = (int) scroll;
            for (Widget c : children) { c.moveBy(0, -off); try { any |= c.mouseUp(mx, my, b); } finally { c.moveBy(0, off); } }
            return any;
        }
        @Override public boolean scroll(double mx, double my, double amount) {
            if (!contains(mx, my)) return false;
            if (dispatch(mx, my, c -> c.scroll(mx, my, amount))) return true;
            if (maxScroll() > 0) { scroll = Math.max(0, Math.min(maxScroll(), scroll - amount * 18)); return true; }
            return false;
        }
        @Override public boolean key(int key, int mods) {
            for (Widget c : children) if (c.isVisible() && c.key(key, mods)) return true;
            return false;
        }
        @Override public boolean chars(String s) {
            for (Widget c : children) if (c.isVisible() && c.chars(s)) return true;
            return false;
        }
        @Override public boolean focused() { for (Widget c : children) if (c.focused()) return true; return false; }
        @Override public void unfocus() { for (Widget c : children) c.unfocus(); }
        @Override public void moveBy(int dx, int dy) { super.moveBy(dx, dy); for (Widget c : children) c.moveBy(dx, dy); }

        /** Tooltip of the widget under the mouse. */
        public String tooltipAt(int mx, int my) {
            if (!contains(mx, my)) return null;
            int off = (int) scroll;
            for (int i = children.size() - 1; i >= 0; i--) {
                Widget c = children.get(i);
                if (!c.isVisible()) continue;
                if (c instanceof Group g) {
                    g.moveBy(0, -off);
                    String t;
                    try { t = g.tooltipAt(mx, my); } finally { g.moveBy(0, off); }
                    if (t != null) return t;
                } else if (mx >= c.x && mx < c.x + c.w && my >= c.y - off && my < c.y - off + c.h) {
                    String t = c.tooltip.get();
                    if (t != null) return t;
                }
            }
            return null;
        }

        /** All widgets, depth-first (for tests). */
        public List<Widget> all() {
            List<Widget> out = new ArrayList<>();
            for (Widget c : children) { out.add(c); if (c instanceof Group g) out.addAll(g.all()); }
            return out;
        }
    }
}
