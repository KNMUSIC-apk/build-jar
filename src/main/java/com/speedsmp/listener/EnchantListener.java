package com.speedsmp.listener;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.service.Features;
import java.util.function.Supplier;
import org.bukkit.entity.Player;
import org.bukkit.enchantments.EnchantmentOffer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;

/** Enchant dễ: mỗi lựa chọn chỉ tốn xp-cost cấp kinh nghiệm. Số kệ sách vẫn do vanilla quyết định. */
public final class EnchantListener implements Listener {

    private final Supplier<Settings> settings;
    private final Features features;

    public EnchantListener(Supplier<Settings> settings, Features features) {
        this.settings = settings;
        this.features = features;
    }

    @EventHandler
    public void onPrepare(PrepareItemEnchantEvent event) {
        Settings s = settings.get();
        Player player = event.getEnchanter();
        if (!features.canUse(player, Feature.ENCHANT)) {
            return;
        }
        if (!s.enchantWorldAllowed(player.getWorld().getName())) {
            return;
        }
        for (EnchantmentOffer offer : event.getOffers()) {
            if (offer != null) {
                offer.setCost(s.enchantXpCost());
            }
        }
    }
}
