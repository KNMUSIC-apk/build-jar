package com.randomtp.hook;

import com.randomtp.model.Cooldown;
import com.randomtp.service.RtpService;
import java.util.Locale;
import java.util.UUID;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * PlaceholderAPI: %randomtp_cooldown% (giây còn lại), %randomtp_can_use% (true/false),
 * %randomtp_last_world%. Chỉ đăng ký khi PlaceholderAPI đang bật.
 */
public final class RtpExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final RtpService service;

    public RtpExpansion(JavaPlugin plugin, RtpService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @Override
    public String getIdentifier() {
        return "randomtp";
    }

    @Override
    public String getAuthor() {
        return "RandomTP";
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (player == null) {
            return "";
        }
        UUID id = player.getUniqueId();
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "cooldown" -> String.valueOf(service.remainingSeconds(id));
            case "can_use" -> String.valueOf(service.remainingSeconds(id) == 0);
            case "last_world" -> lastWorld(id);
            default -> null;
        };
    }

    private String lastWorld(UUID id) {
        Cooldown last = service.lastRtp(id);
        return last == null ? "" : last.world();
    }
}
