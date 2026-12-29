package com.speedsmp.hook;

import com.speedsmp.config.Feature;
import com.speedsmp.service.Features;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

/** Placeholder %speedsmp_<tính năng>% trả về on hoặc off. Chỉ được nạp khi PlaceholderAPI đang chạy. */
public final class SpeedPlaceholders extends PlaceholderExpansion {

    private final Plugin plugin;
    private final Features features;

    public SpeedPlaceholders(Plugin plugin, Features features) {
        this.plugin = plugin;
        this.features = features;
    }

    @Override
    public String getIdentifier() {
        return "speedsmp";
    }

    @Override
    public String getAuthor() {
        return "SpeedSMP";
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
        Feature feature = Feature.parse(params);
        if (player == null || feature == null) {
            return "";
        }
        return features.enabledFor(player.getUniqueId(), feature) ? "on" : "off";
    }
}
