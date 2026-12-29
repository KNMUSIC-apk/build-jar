package com.speedsmp.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

/** One theme per plugin, used by menus and chat alike. */
public record Theme(String from, String to, String ink, Material frame, Material accent) {
    public static final Theme OCEAN = new Theme("#4facfe", "#00f2fe", "#0b4f8a", Material.BLACK_STAINED_GLASS_PANE, Material.CYAN_STAINED_GLASS_PANE);
    public static final Theme SUNSET = new Theme("#ff5f6d", "#ffc371", "#8a1f2b", Material.BLACK_STAINED_GLASS_PANE, Material.ORANGE_STAINED_GLASS_PANE);
    public static final Theme ROYAL = new Theme("#a18cd1", "#fbc2eb", "#4b2a7b", Material.BLACK_STAINED_GLASS_PANE, Material.PURPLE_STAINED_GLASS_PANE);
    public static final Theme FOREST = new Theme("#56ab2f", "#a8e063", "#2b5d12", Material.BLACK_STAINED_GLASS_PANE, Material.GREEN_STAINED_GLASS_PANE);
    public static final Theme MONO = new Theme("#f5f5f5", "#a0a0a0", "#2b2b2b", Material.BLACK_STAINED_GLASS_PANE, Material.LIGHT_GRAY_STAINED_GLASS_PANE);

    public static final String TEXT = "#d4d4d4";
    public static final String MUTED = "#7f7f7f";
    public static final String SUCCESS = "#5dff8b";
    public static final String DANGER = "#ff5f5f";
    public static final String GOLD = "#ffd166";

    /** MiniMessage for a heading. Pass trusted text only (see Style.escape). */
    public String title(String text) {
        return "<gradient:" + from + ":" + to + "><bold>" + text + "</bold></gradient>";
    }

    /** Inventory titles sit on light gray, so they use the dark ink color. */
    public Component inventoryTitle(String text) {
        return Component.text(text, TextColor.fromHexString(ink)).decorate(TextDecoration.BOLD);
    }

    public TextColor color() {
        return TextColor.fromHexString(from);
    }
}
