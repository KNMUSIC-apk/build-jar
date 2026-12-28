package com.randomtp.gui;

import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** 54 slots, 28 entries per page. Load entries before opening; no I/O in entries(). */
public abstract class PagedMenu<T> extends Menu {
    private static final int[] CONTENT = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43};
    private int page;

    protected PagedMenu(Plugin plugin, Component title) {
        super(plugin, 6, title);
    }

    protected abstract List<T> entries(Player viewer);

    protected abstract ItemStack icon(T entry);

    protected abstract void select(Player player, T entry, InventoryClickEvent event);

    @Override
    protected void draw(Player viewer) {
        border(Material.GRAY_STAINED_GLASS_PANE);
        List<T> all = entries(viewer);
        int pages = Math.max(1, (all.size() + CONTENT.length - 1) / CONTENT.length);
        page = Math.clamp(page, 0, pages - 1);
        int start = page * CONTENT.length;
        for (int i = 0; i < CONTENT.length && start + i < all.size(); i++) {
            T entry = all.get(start + i);
            button(CONTENT[i], icon(entry), event -> select(viewer, entry, event));
        }
        if (all.isEmpty()) {
            set(22, Items.of(Material.STRUCTURE_VOID, "<gray>Chưa có gì ở đây"));
        }
        set(4, Items.of(Material.BOOK, "<aqua>Trang " + (page + 1) + "/" + pages));
        if (page > 0) {
            button(48, Items.of(Material.SPECTRAL_ARROW, "<yellow>Trang trước"), event -> {
                page--;
                redraw(viewer);
            });
        }
        if (page < pages - 1) {
            button(50, Items.of(Material.SPECTRAL_ARROW, "<yellow>Trang sau"), event -> {
                page++;
                redraw(viewer);
            });
        }
        button(49, Items.of(Material.BARRIER, "<red>Đóng"), event -> later(viewer, viewer::closeInventory));
    }
}
