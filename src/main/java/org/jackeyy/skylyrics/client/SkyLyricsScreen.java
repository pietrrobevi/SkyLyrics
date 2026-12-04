package org.jackeyy.skylyrics.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jackeyy.skylyrics.core.SafeMode;
import org.jackeyy.skylyrics.ui.SkyMenu;

import java.nio.file.Path;
import java.util.List;

/** Thin Minecraft screen around {@link SkyMenu}. No blur, so the sky stays visible. */
public final class SkyLyricsScreen extends Screen {
    private final SkyMenu menu;
    private final net.minecraft.client.KeyMapping openKey;

    public SkyLyricsScreen(SkyMenu menu, net.minecraft.client.KeyMapping openKey) {
        super(Component.translatable("screen.skylyrics.title"));
        this.menu = menu;
        this.openKey = openKey;
    }

    public SkyMenu menu() { return menu; }

    @Override
    protected void init() {
        SafeMode.run(SafeMode.Part.MENU, () -> menu.layout(width, height));
        if (!SafeMode.enabled(SafeMode.Part.MENU)) onClose();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        SafeMode.run(SafeMode.Part.MENU, () -> menu.render(new McPainter(g, font), mx, my, System.currentTimeMillis()));
        if (!SafeMode.enabled(SafeMode.Part.MENU)) {
            g.drawString(font, "Sky Lyrics menu had a problem and was switched off. See config/skylyrics/errors.log", 8, 8, 0xFFFF5A5A, true);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        // deliberately empty: no blur or dark overlay, the lyrics in the sky stay visible
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.mouseDown(e.x(), e.y(), e.button()), false);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.mouseUp(e.x(), e.y(), e.button()), false);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.mouseDrag(e.x(), e.y(), e.button()), false);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.scroll(x, y, v), false);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (!SafeMode.enabled(SafeMode.Part.MENU)) { onClose(); return true; }
        boolean isOpen = openKey.matches(e);
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.key(e.key(), e.modifiers(), isOpen), false);
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        return SafeMode.call(SafeMode.Part.MENU, () -> menu.chars(e.codepointAsString()), false);
    }

    @Override
    public void onFilesDrop(List<Path> files) {
        SafeMode.run(SafeMode.Part.LIBRARY, () -> menu.filesDropped(files));
    }

    @Override
    public void removed() {
        SafeMode.run(SafeMode.Part.MENU, menu::onClose);
        super.removed();
    }
}
