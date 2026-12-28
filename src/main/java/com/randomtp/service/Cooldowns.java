package com.randomtp.service;

import com.randomtp.config.Settings;
import com.randomtp.config.WorldSettings;
import com.randomtp.model.Cooldown;
import com.randomtp.storage.Database;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

/** Hồi chiêu RTP theo người chơi. Đọc từ bộ nhớ; ghi thành công qua Database, còn hồi chiêu thất bại chỉ trong bộ nhớ. */
final class Cooldowns {
    private static final String TIER = "randomtp.cooldown.";

    private final Map<UUID, Cooldown> byPlayer = new ConcurrentHashMap<>();
    /** Mốc thời điểm được RTP lại sau một lần tìm vị trí thất bại. */
    private final Map<UUID, Long> failedUntil = new ConcurrentHashMap<>();
    private final Database database;

    Cooldowns(Database database, Map<UUID, Cooldown> loaded) {
        this.database = database;
        byPlayer.putAll(loaded);
    }

    Cooldown last(UUID id) {
        return byPlayer.get(id);
    }

    void record(UUID id, String world, long now) {
        Cooldown cooldown = new Cooldown(now, world);
        byPlayer.put(id, cooldown);
        database.saveCooldown(id, cooldown);
    }

    void recordFailure(UUID id, long now, int seconds) {
        if (seconds > 0) {
            failedUntil.put(id, now + seconds * 1000L);
        }
    }

    /** Lớn hơn giữa hồi chiêu thành công và hồi chiêu sau thất bại. */
    long leftMillis(Player player, WorldSettings ws, Settings cfg) {
        long now = System.currentTimeMillis();
        long failLeft = Math.max(0, failedUntil.getOrDefault(player.getUniqueId(), 0L) - now);
        Cooldown cooldown = byPlayer.get(player.getUniqueId());
        long successLeft = 0;
        if (cooldown != null) {
            long end = cooldown.lastRtpMillis() + seconds(player, ws, cfg) * 1000L;
            successLeft = Math.max(0, end - now);
        }
        return Math.max(failLeft, successLeft);
    }

    /** Thấp nhất trong randomtp.cooldown.<n> thắng; không có thì dùng cấu hình thế giới. */
    private static long seconds(Player player, WorldSettings ws, Settings cfg) {
        int base = ws != null ? ws.cooldownSeconds() : cfg.cooldown().defaultSeconds();
        if (!cfg.cooldown().tiered()) {
            return base;
        }
        int best = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            String perm = info.getPermission();
            if (info.getValue() && perm.startsWith(TIER)) {
                int n = parse(perm.substring(TIER.length()));
                if (n >= 0 && (best < 0 || n < best)) {
                    best = n;
                }
            }
        }
        return best >= 0 ? best : base;
    }

    private static int parse(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
