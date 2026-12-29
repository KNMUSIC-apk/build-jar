package com.speedsmp.service;

import com.speedsmp.util.Blocks;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;
import org.bukkit.block.Block;

/**
 * Ghi nhớ người mở lò nung và giá pha thuốc gần nhất, cùng toggle của họ tại thời điểm mở.
 * Lưu sẵn toggle để không phụ thuộc cache khi người chơi đã thoát.
 */
public final class ContainerOwners {

    /** Người mở gần nhất và toggle smelt/brew của họ lúc mở. */
    public record Claim(UUID player, boolean smelt, boolean brew) {
    }

    private final Map<String, Claim> owners = new ConcurrentHashMap<>();

    public static boolean isContainer(Material material) {
        return material == Material.FURNACE || material == Material.BLAST_FURNACE
                || material == Material.SMOKER || material == Material.BREWING_STAND;
    }

    public void claim(Block block, Claim claim) {
        owners.put(Blocks.key(block), claim);
    }

    /** Người mở gần nhất, hoặc null nếu chưa ai mở. */
    public Claim ownerOf(Block block) {
        return owners.get(Blocks.key(block));
    }

    public void forget(Block block) {
        owners.remove(Blocks.key(block));
    }
}
