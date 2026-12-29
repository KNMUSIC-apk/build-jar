package com.speedsmp.service;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

/** Phá từng khối cho chặt cây và đào mạch: hỏi claim, trừ độ bền công cụ, dừng khi công cụ hỏng. */
public final class ChainBreaker {

    public enum Step {
        /** Khối đã phá, tiếp tục. */
        DONE,
        /** Khối bị claim chặn, bỏ qua và tiếp tục. */
        PROTECTED,
        /** Công cụ không còn phù hợp, dừng. */
        STOP,
        /** Khối đã phá nhưng công cụ vừa hỏng, dừng. */
        TOOL_BROKE
    }

    private final PlacedLogs placed;
    private volatile boolean running;

    public ChainBreaker(PlacedLogs placed) {
        this.placed = placed;
    }

    /** Đang phát sự kiện giả của chính plugin, listener cần bỏ qua để tránh lặp. */
    public boolean isRunning() {
        return running;
    }

    public Step step(Player player, Block block, Predicate<Material> toolOk, boolean doubled, boolean respectProtection) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!toolOk.test(hand.getType())) {
            return Step.STOP;
        }
        if (!permitted(player, block, respectProtection)) {
            return Step.PROTECTED;
        }
        Collection<ItemStack> extra = doubled ? block.getDrops(hand, player) : List.of();
        block.breakNaturally(hand.clone());
        Location center = block.getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack drop : extra) {
            block.getWorld().dropItemNaturally(center, drop);
        }
        placed.forget(block);
        return damage(player, hand) ? Step.TOOL_BROKE : Step.DONE;
    }

    /** Người chơi được phá khối này không: luôn true nếu không tôn trọng claim hoặc có quyền bỏ qua. */
    public boolean permitted(Player player, Block block, boolean respectProtection) {
        if (!respectProtection || player.hasPermission("speedsmp.bypass.protection")) {
            return true;
        }
        return allowed(player, block);
    }

    /** Hỏi các plugin claim qua BlockBreakEvent giả. */
    private boolean allowed(Player player, Block block) {
        BlockBreakEvent check = new BlockBreakEvent(block, player);
        running = true;
        try {
            Bukkit.getPluginManager().callEvent(check);
        } finally {
            running = false;
        }
        return !check.isCancelled();
    }

    /** Trừ độ bền theo Unbreaking. Trả về true nếu công cụ hỏng. */
    private boolean damage(Player player, ItemStack hand) {
        ItemMeta meta = hand.getItemMeta();
        if (!(meta instanceof Damageable durability) || meta.isUnbreakable()) {
            return false;
        }
        int unbreaking = hand.getEnchantmentLevel(Enchantment.UNBREAKING);
        if (ThreadLocalRandom.current().nextDouble() >= 1.0 / (unbreaking + 1)) {
            return false;
        }
        durability.setDamage(durability.getDamage() + 1);
        if (durability.getDamage() >= hand.getType().getMaxDurability()) {
            player.getInventory().setItemInMainHand(null);
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1f, 1f);
            return true;
        }
        hand.setItemMeta(durability);
        player.getInventory().setItemInMainHand(hand);
        return false;
    }
}
