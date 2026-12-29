package com.speedsmp.service;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.service.ContainerOwners.Claim;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/** Quy tắc bật/tắt: hiệu lực = công tắc global AND quyền AND toggle của người chơi. */
public final class Features {

    private final Supplier<Settings> settings;
    private final ToggleService toggles;

    public Features(Supplier<Settings> settings, ToggleService toggles) {
        this.settings = settings;
        this.toggles = toggles;
    }

    public boolean globalOn(Feature feature) {
        return settings.get().globalOn(feature);
    }

    /** Người chơi đang dùng được tính năng này không. */
    public boolean canUse(Player player, Feature feature) {
        if (!globalOn(feature)) {
            return false;
        }
        if (feature.permission() != null && !player.hasPermission(feature.permission())) {
            return false;
        }
        return toggles.playerEnabled(player.getUniqueId(), feature);
    }

    /**
     * Lò nung và giá pha thuốc: toggle của người mở gần nhất (lưu lúc mở) quyết định,
     * không ai mở thì dùng mặc định.
     */
    public boolean blockOn(Claim claim, Feature feature) {
        if (!globalOn(feature)) {
            return false;
        }
        if (claim == null) {
            return settings.get().defaultEnabled();
        }
        return switch (feature) {
            case SMELT -> claim.smelt();
            case BREW -> claim.brew();
            default -> false;
        };
    }

    /** Hiệu lực cho người chơi bất kỳ (dùng cho PlaceholderAPI, không kiểm tra quyền). */
    public boolean enabledFor(UUID id, Feature feature) {
        return globalOn(feature) && toggles.playerEnabled(id, feature);
    }

    /** Toggle riêng đã lưu, dùng khi ghi nhớ người mở lò. */
    public boolean playerToggle(UUID id, Feature feature) {
        return toggles.playerEnabled(id, feature);
    }
}
