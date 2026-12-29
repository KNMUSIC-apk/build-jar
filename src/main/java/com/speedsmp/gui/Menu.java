package com.speedsmp.gui;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** One instance per player and opening. */
public abstract class Menu implements InventoryHolder {
    protected final Plugin plugin;
    private final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
    private final Inventory inventory;
    private long lastClick = System.nanoTime() - 1_000_000_000L;

    protected Menu(Plugin plugin, int rows, Component title) {
        this.plugin = plugin;
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
    }

    protected abstract void draw(Player viewer);

    public void open(Player player) {
        redraw(player);
        player.openInventory(inventory);
    }

    /** Use when opening or closing from inside a click. */
    public void openLater(Player player) {
        later(player, () -> open(player));
    }

    protected final void later(Player player, Runnable action) {
        player.getScheduler().run(plugin, task -> action.run(), null);
    }

    protected final void redraw(Player viewer) {
        inventory.clear();
        actions.clear();
        draw(viewer);
    }

    protected final void set(int slot, ItemStack icon) {
        inventory.setItem(slot, icon);
    }

    protected final void button(int slot, ItemStack icon, Consumer<InventoryClickEvent> action) {
        set(slot, icon);
        actions.put(slot, action);
    }

    protected final void border(Material pane) {
        for (int i = 0; i < inventory.getSize(); i++) {
            int column = i % 9;
            if (i < 9 || i >= inventory.getSize() - 9 || column == 0 || column == 8) {
                set(i, Items.filler(pane));
            }
        }
    }

    public enum Frame { FILLED, ROWS, CORNERS }

    /** Call first; buttons set afterwards replace the panes. */
    protected final void frame(Frame style, Theme theme) {
        int rows = inventory.getSize() / 9;
        for (int i = 0; i < inventory.getSize(); i++) {
            int row = i / 9;
            int column = i % 9;
            boolean edgeRow = row == 0 || row == rows - 1;
            boolean corner = (edgeRow && (column <= 1 || column >= 7))
                    || ((column == 0 || column == 8) && (row == 1 || row == rows - 2) && rows > 3);
            if (corner) {
                set(i, Items.filler(theme.accent()));
            } else if (style == Frame.FILLED || (style == Frame.ROWS && edgeRow)) {
                set(i, Items.filler(theme.frame()));
            }
        }
    }

    protected final void toggle(int slot, String label, BooleanSupplier current, Consumer<Boolean> save, Player viewer) {
        boolean on = current.getAsBoolean();
        button(slot, Items.of(on ? Material.LIME_DYE : Material.GRAY_DYE, "<white>" + label,
                on ? "<green>✔ Đang bật" : "<red>✘ Đang tắt", "", "<yellow>▶ Click để đổi"), event -> {
            save.accept(!on);
            redraw(viewer);
        });
    }

    final void handle(InventoryClickEvent event) {
        Consumer<InventoryClickEvent> action = actions.get(event.getRawSlot());
        long now = System.nanoTime();
        if (action == null || now - lastClick < 150_000_000L) {
            return;
        }
        lastClick = now;
        action.accept(event);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
