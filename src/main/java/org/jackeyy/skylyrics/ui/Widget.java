package org.jackeyy.skylyrics.ui;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Base widget with absolute bounds. */
public abstract class Widget {
    public int x, y, w, h;
    public BooleanSupplier visible = () -> true;
    public BooleanSupplier enabled = () -> true;
    public Supplier<String> tooltip = () -> null;

    protected Widget(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; }

    public boolean contains(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    public boolean isVisible() { return visible.getAsBoolean(); }
    public boolean isEnabled() { return enabled.getAsBoolean(); }

    public abstract void render(Painter p, int mx, int my, long nowMs);

    /** @return true if handled */
    public boolean mouseDown(double mx, double my, int button) { return false; }
    public boolean mouseDrag(double mx, double my, int button) { return false; }
    public boolean mouseUp(double mx, double my, int button) { return false; }
    public boolean scroll(double mx, double my, double amount) { return false; }
    public boolean key(int key, int mods) { return false; }
    public boolean chars(String s) { return false; }
    public boolean focused() { return false; }
    public void unfocus() { }

    public Widget tip(String t) { tooltip = () -> t; return this; }
    public Widget tip(Supplier<String> t) { tooltip = t; return this; }
    public Widget showIf(BooleanSupplier b) { visible = b; return this; }
    public Widget enableIf(BooleanSupplier b) { enabled = b; return this; }
    public void moveBy(int dx, int dy) { x += dx; y += dy; }
}
