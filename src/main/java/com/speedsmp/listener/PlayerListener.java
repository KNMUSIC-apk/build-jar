package com.speedsmp.listener;

import com.speedsmp.config.Feature;
import com.speedsmp.service.ContainerOwners;
import com.speedsmp.service.Features;
import com.speedsmp.service.ToggleService;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Nạp toggle khi vào server, giải phóng khi thoát và ghi nhớ ai vừa mở lò nung hoặc giá pha thuốc. */
public final class PlayerListener implements Listener {

    private final ToggleService toggles;
    private final Features features;
    private final ContainerOwners owners;

    public PlayerListener(ToggleService toggles, Features features, ContainerOwners owners) {
        this.toggles = toggles;
        this.features = features;
        this.owners = owners;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        toggles.load(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        toggles.unload(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        InventoryType type = event.getInventory().getType();
        if (type != InventoryType.FURNACE && type != InventoryType.BLAST_FURNACE
                && type != InventoryType.SMOKER && type != InventoryType.BREWING) {
            return;
        }
        Location location = event.getInventory().getLocation();
        if (location == null) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        UUID id = player.getUniqueId();
        owners.claim(location.getBlock(), new ContainerOwners.Claim(id,
                features.playerToggle(id, Feature.SMELT), features.playerToggle(id, Feature.BREW)));
    }
}
