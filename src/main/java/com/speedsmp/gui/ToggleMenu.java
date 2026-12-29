package com.speedsmp.gui;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Messages;
import com.speedsmp.service.Features;
import com.speedsmp.service.ToggleService;
import com.speedsmp.util.Notify;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Menu 27 ô: bật/tắt từng tính năng của chính người chơi. Ô không có quyền hiện barrier. */
public final class ToggleMenu extends Menu {

    private final Messages messages;
    private final Features features;
    private final ToggleService toggles;

    public ToggleMenu(Plugin plugin, Messages messages, Features features, ToggleService toggles) {
        super(plugin, 3, messages.get("gui-title"));
        this.messages = messages;
        this.features = features;
        this.toggles = toggles;
    }

    @Override
    protected void draw(Player viewer) {
        frame(Frame.FILLED, Theme.OCEAN);
        slot(10, Feature.SMELT, Material.FURNACE, viewer);
        slot(12, Feature.BREW, Material.BREWING_STAND, viewer);
        slot(14, Feature.DOUBLEDROP, Material.DIAMOND_PICKAXE, viewer);
        slot(16, Feature.TREEFELL, Material.DIAMOND_AXE, viewer);
        slot(19, Feature.VEINMINER, Material.IRON_PICKAXE, viewer);
        slot(21, Feature.ENCHANT, Material.ENCHANTING_TABLE, viewer);
        ItemStack info = Card.of(Theme.OCEAN, Material.BOOK).title("", "Trạng thái của bạn")
                .text("Gửi trạng thái các tính năng vào chat.").build();
        button(22, info, event -> sendStatus(viewer));
        ItemStack close = Card.of(Theme.OCEAN, Material.OAK_DOOR).title("", "Đóng").build();
        button(26, close, event -> viewer.closeInventory());
    }

    private void slot(int slot, Feature feature, Material icon, Player viewer) {
        UUID id = viewer.getUniqueId();
        if (feature.permission() != null && !viewer.hasPermission(feature.permission())) {
            ItemStack locked = Card.of(Theme.OCEAN, Material.BARRIER).title("", feature.label())
                    .locked("Bạn không có quyền dùng tính năng này").build();
            button(slot, locked, event -> {
            });
            return;
        }
        boolean global = features.globalOn(feature);
        boolean mine = toggles.playerEnabled(id, feature);
        String state = !global ? "Tắt toàn server" : (mine ? "Đang bật" : "Đang tắt");
        ItemStack item = Card.of(Theme.OCEAN, icon)
                .title(mine && global ? "✔" : "✘", feature.label())
                .text(feature.description())
                .stat("Trạng thái", state)
                .action("▶ Click để đổi")
                .build();
        button(slot, item, event -> {
            if (feature.permission() != null && !viewer.hasPermission(feature.permission())) {
                Notify.send(messages, viewer, "no-permission");
                redraw(viewer);
                return;
            }
            boolean next = !toggles.playerEnabled(id, feature);
            toggles.set(id, feature, next);
            Notify.send(messages, viewer, "toggle-success",
                    "state", Notify.word(messages, next ? "word-on" : "word-off"),
                    "feature", feature.label());
            if (!features.globalOn(feature)) {
                Notify.send(messages, viewer, "toggle-server-off", "feature", feature.label());
            }
            redraw(viewer);
        });
    }

    private void sendStatus(Player viewer) {
        String[] values = new String[2 * Feature.values().length + 2];
        values[0] = "player";
        values[1] = viewer.getName();
        int i = 2;
        for (Feature feature : Feature.values()) {
            values[i++] = feature.key();
            values[i++] = Notify.word(messages, features.enabledFor(viewer.getUniqueId(), feature) ? "word-on" : "word-off");
        }
        Notify.send(messages, viewer, "info-player", values);
    }
}
