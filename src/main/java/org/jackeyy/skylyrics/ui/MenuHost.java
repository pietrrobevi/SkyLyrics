package org.jackeyy.skylyrics.ui;

import java.nio.file.Path;

/** Game-side services the menu needs. Tests provide a fake. */
public interface MenuHost {
    void close();
    void openFolder(Path dir);
    void openUrl(String url);
    String clipboard();
    void setClipboard(String s);
    void saveConfig();
    /** "Place here": remember the current view direction as the anchor. Returns a message. */
    String placeHere();
    String openKeyName();
    /** Null when Poppins loaded fine. */
    String fontWarning();
    /** Null when the sky display works. */
    String skyWarning();
    /** A calm note about how the sky is drawn right now (for example a shader pack is on), or null. */
    default String skyNote() { return null; }

    /** Removes the lyric text from the sky and draws it fresh. Settings are not touched. */
    default String resetLyrics() { return "Lyrics redrawn"; }
    boolean inWorld();
}
