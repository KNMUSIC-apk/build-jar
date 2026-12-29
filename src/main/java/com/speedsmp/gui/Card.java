package com.speedsmp.gui;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** Builds a button with the same anatomy everywhere: name, category, description, stats, action. */
public final class Card {
    private final Theme theme;
    private final Material material;
    private final List<String> description = new ArrayList<>();
    private final List<String> stats = new ArrayList<>();
    private String icon = "✦";
    private String title = "";
    private String category;
    private String action;
    private String locked;
    private boolean glow;

    private Card(Theme theme, Material material) {
        this.theme = theme;
        this.material = material;
    }

    public static Card of(Theme theme, Material material) {
        return new Card(theme, material);
    }

    public Card title(String icon, String title) {
        this.icon = icon;
        this.title = title;
        return this;
    }

    public Card category(String category) {
        this.category = category;
        return this;
    }

    /** Plain sentence, wrapped automatically. */
    public Card text(String sentence) {
        Style.wrap(sentence, 32).forEach(line -> description.add("<" + Theme.TEXT + ">" + line));
        return this;
    }

    public Card stat(String label, String value) {
        stats.add("<" + theme.from() + ">▪ <" + Theme.MUTED + ">" + label + ": <white>" + value);
        return this;
    }

    public Card action(String action) {
        this.action = action;
        return this;
    }

    public Card locked(String reason) {
        this.locked = reason;
        return this;
    }

    /** Marks the selected or claimable entry. */
    public Card glow() {
        this.glow = true;
        return this;
    }

    public ItemStack build() {
        List<String> lore = new ArrayList<>();
        if (category != null) {
            lore.add("<" + Theme.MUTED + ">" + category);
        }
        section(lore, description);
        section(lore, stats);
        if (locked != null) {
            section(lore, List.of("<" + Theme.DANGER + ">✘ " + locked));
        } else if (action != null) {
            section(lore, List.of("<" + theme.to() + ">▶ " + action));
        }
        String name = locked == null
                ? "<" + theme.from() + ">" + icon + " " + theme.title(title)
                : "<" + Theme.MUTED + ">" + icon + " " + title;
        ItemStack item = Items.of(material, name, lore.toArray(String[]::new));
        if (glow) {
            item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        return item;
    }

    private static void section(List<String> lore, List<String> lines) {
        if (lines.isEmpty()) {
            return;
        }
        if (!lore.isEmpty()) {
            lore.add("");
        }
        lore.addAll(lines);
    }
}
