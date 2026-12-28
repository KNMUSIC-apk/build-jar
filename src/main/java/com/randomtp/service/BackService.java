package com.randomtp.service;

import com.randomtp.config.Messages;
import com.randomtp.config.Settings;
import com.randomtp.model.BackRecord;
import com.randomtp.storage.Database;
import com.randomtp.util.TimeText;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Vị trí trước RTP cho /rtp back: dùng một lần trong TTL, không hoàn tiền, không reset hồi chiêu. */
final class BackService {
    private final JavaPlugin plugin;
    private final Database database;
    private final Messages messages;
    private final Map<UUID, BackRecord> records = new ConcurrentHashMap<>();
    private final Map<UUID, Long> usedAt = new ConcurrentHashMap<>();

    BackService(JavaPlugin plugin, Database database, Messages messages, Map<UUID, BackRecord> loaded) {
        this.plugin = plugin;
        this.database = database;
        this.messages = messages;
        records.putAll(loaded);
    }

    void remember(UUID id, BackRecord record) {
        records.put(id, record);
        database.saveBack(id, record);
    }

    void back(Player player, Settings cfg) {
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (!cfg.back().enabled()) {
            send(player, "rtp-back-disabled");
            return;
        }
        if (!player.hasPermission("randomtp.back")) {
            send(player, "no-permission");
            return;
        }
        Long used = usedAt.get(id);
        if (used != null && cfg.back().cooldownSeconds() > 0 && !player.hasPermission("randomtp.back.nocooldown")) {
            long left = used + cfg.back().cooldownSeconds() * 1000L - now;
            if (left > 0) {
                send(player, "rtp-back-cooldown",
                        Placeholder.unparsed("time", TimeText.format(TimeText.ceilSeconds(left))));
                return;
            }
        }
        BackRecord back = records.remove(id);
        database.deleteBack(id);
        World world = back == null ? null : Bukkit.getWorld(back.world());
        if (back == null || world == null || now - back.createdAtMillis() > cfg.back().ttlSeconds() * 1000L) {
            send(player, "rtp-back-expired");
            return;
        }
        usedAt.put(id, now);
        Location target = new Location(world, back.x(), back.y(), back.z(), back.yaw(), back.pitch());
        player.teleportAsync(target).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            Player again = Bukkit.getPlayer(id);
            if (again != null) {
                send(again, Boolean.TRUE.equals(ok) && err == null ? "rtp-back-success" : "rtp-teleport-fail");
            }
        }));
    }

    private void send(Player player, String key, TagResolver... r) {
        player.sendMessage(messages.line(key, r));
    }
}
