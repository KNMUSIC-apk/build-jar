package com.randomtp.gui;

import java.util.Arrays;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

public final class Items {
    private Items() {}

    /** Never concatenate player input into these strings. */
    public static ItemStack of(Material material, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(text(name));
            meta.lore(Arrays.stream(lore).map(Items::text).toList());
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        });
        return item;
    }

    public static ItemStack filler(Material pane) {
        ItemStack item = new ItemStack(pane);
        item.editMeta(meta -> meta.setHideTooltip(true));
        return item;
    }

    private static Component text(String raw) {
        return MiniMessage.miniMessage().deserialize(raw)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
