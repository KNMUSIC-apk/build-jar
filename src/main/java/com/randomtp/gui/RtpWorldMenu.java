package com.randomtp.gui;

import com.randomtp.config.Messages;
import com.randomtp.config.Settings;
import com.randomtp.config.WorldSettings;
import com.randomtp.model.Cooldown;
import com.randomtp.service.RtpService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Menu chọn thế giới cho /rtp và /rtp gui. Cấu hình lấy tại thời điểm mở. */
public final class RtpWorldMenu extends Menu {
    private static final int SLOT_INFO = 22;
    private static final int SLOT_BACK = 16;
    private static final int SLOT_CLOSE = 18;

    private final RtpService service;
    private final Messages messages;
    private final Settings settings;

    public RtpWorldMenu(JavaPlugin plugin, RtpService service, Messages messages, Settings settings) {
        super(plugin, settings.gui().size() / 9,
                MiniMessage.miniMessage().deserialize(settings.gui().title()));
        this.service = service;
        this.messages = messages;
        this.settings = settings;
    }

    @Override
    protected void draw(Player viewer) {
        Settings.Gui gui = settings.gui();
        int size = gui.size();
        for (int i = 0; i < size; i++) {
            set(i, Items.filler(gui.fill()));
        }
        for (Map.Entry<String, Settings.GuiButton> entry : gui.buttons().entrySet()) {
            if (inside(entry.getValue().slot(), size)) {
                drawWorld(viewer, entry.getKey(), entry.getValue());
            }
        }
        drawInfo(viewer, size);
        if (settings.back().enabled() && service.allowed(viewer, "randomtp.back") && inside(SLOT_BACK, size)) {
            button(SLOT_BACK, Items.of(Material.ENDER_PEARL, messages.raw("gui-back"),
                    messages.raw("gui-back-lore")), event -> later(viewer, () -> {
                viewer.closeInventory();
                service.back(viewer);
            }));
        }
        if (inside(SLOT_CLOSE, size)) {
            button(SLOT_CLOSE, Items.of(Material.BARRIER, messages.raw("gui-close")),
                    event -> later(viewer, viewer::closeInventory));
        }
    }

    private void drawWorld(Player viewer, String worldName, Settings.GuiButton button) {
        World world = Bukkit.getWorld(worldName);
        WorldSettings ws = settings.worlds().get(worldName);
        if (world == null || ws == null || !ws.enabled()) {
            set(button.slot(), Items.of(Material.BARRIER, messages.raw("gui-unavailable"),
                    messages.raw("gui-unavailable-lore")));
            return;
        }
        if (!service.allowed(viewer, "randomtp.gui." + worldName) || !service.allowed(viewer, "randomtp.world." + worldName)) {
            return;
        }
        List<String> lore = new ArrayList<>(button.lore());
        lore.add("");
        lore.add(messages.raw("gui-click-hint"));
        button(button.slot(), Items.of(button.material(), button.name(), lore.toArray(String[]::new)),
                event -> later(viewer, () -> {
                    viewer.closeInventory();
                    service.request(viewer, worldName);
                }));
    }

    private void drawInfo(Player viewer, int size) {
        if (!inside(SLOT_INFO, size)) {
            return;
        }
        Cooldown last = service.lastRtp(viewer.getUniqueId());
        String lastWorld = last == null ? "-" : last.world();
        set(SLOT_INFO, Items.of(Material.CLOCK, messages.raw("gui-cooldown-info"),
                messages.raw("gui-cooldown-lore").replace("<time>", service.cooldownText(viewer)),
                messages.raw("gui-last-world-lore").replace("<world>", lastWorld)));
    }

    private static boolean inside(int slot, int size) {
        return slot >= 0 && slot < size;
    }
}
