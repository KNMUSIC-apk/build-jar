package com.speedsmp.service;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.util.Blocks;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Cơ hội nhân đôi quặng: roll sau khi Fortune đã được tính, chỉ nhân đôi vật phẩm rơi, không nhân XP. */
public final class OreDoubling {

    private final JavaPlugin plugin;
    private final Supplier<Settings> settings;
    private final Features features;

    public OreDoubling(JavaPlugin plugin, Supplier<Settings> settings, Features features) {
        this.plugin = plugin;
        this.settings = settings;
        this.features = features;
    }

    /** Xác suất = base + perFortune × cấp Fortune, giới hạn trong [0, 1]. */
    public static double chance(double base, double perFortune, int fortune) {
        return Math.min(1.0, Math.max(0.0, base + perFortune * Math.max(0, fortune)));
    }

    /** Roll một lần cho một khối. Gọi trước khi khối bị phá. */
    public boolean roll(Player player, Block block, ItemStack tool, boolean fromVein) {
        Settings s = settings.get();
        if (!features.canUse(player, Feature.DOUBLEDROP)) {
            return false;
        }
        if (!Blocks.isOre(block.getType()) || !Blocks.isPickaxe(tool.getType())) {
            return false;
        }
        if (fromVein && !(s.doubleOnVein() && s.veinDoubling())) {
            return false;
        }
        if (s.doubleSilkDisables() && tool.containsEnchantment(Enchantment.SILK_TOUCH)) {
            return false;
        }
        if (player.getGameMode() == GameMode.CREATIVE) {
            return false;
        }
        double chance = chance(s.doubleBase(), s.doublePerFortune(), tool.getEnchantmentLevel(Enchantment.FORTUNE));
        return ThreadLocalRandom.current().nextDouble() < chance;
    }

    /** Khối bắt đầu do người chơi phá: thêm một bản sao vật phẩm rơi sau khi khối đã mất. */
    public void applyToOrigin(Player player, Block block, ItemStack tool) {
        if (!roll(player, block, tool, false)) {
            return;
        }
        List<ItemStack> extra = List.copyOf(block.getDrops(tool, player));
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!block.getType().isAir()) {
                return;
            }
            Location center = block.getLocation().add(0.5, 0.5, 0.5);
            for (ItemStack drop : extra) {
                block.getWorld().dropItemNaturally(center, drop);
            }
        });
    }
}
