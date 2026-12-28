package com.randomtp.listener;

import com.randomtp.service.RtpService;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Chuyển sự kiện người chơi vào RtpService: di chuyển, sát thương, đổi thế giới, thoát, bất tử sau RTP. */
public final class TeleportListener implements Listener {
    private final RtpService service;

    public TeleportListener(RtpService service) {
        this.service = service;
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.hasChangedBlock()) {
            service.onMove(event.getPlayer());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (service.isInvulnerable(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        service.onDamage(player, event.getCause());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        service.onWorldChange(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.onQuit(event.getPlayer().getUniqueId());
    }
}
