package com.speedsmp.util;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;

/** Nhận diện khối và công cụ theo tên vật liệu. */
public final class Blocks {

    private Blocks() {
    }

    public static boolean isLog(Material material) {
        return material.name().endsWith("_LOG");
    }

    public static boolean isLeaves(Material material) {
        return material.name().endsWith("_LEAVES");
    }

    public static boolean isOre(Material material) {
        return material.name().endsWith("_ORE") || material == Material.ANCIENT_DEBRIS;
    }

    public static boolean isAxe(Material material) {
        return material.name().endsWith("_AXE");
    }

    public static boolean isPickaxe(Material material) {
        return material.name().endsWith("_PICKAXE");
    }

    /** Đất hợp lệ để cây mọc. */
    public static boolean isGround(Material material) {
        String name = material.name();
        return name.endsWith("DIRT") || name.equals("GRASS_BLOCK") || name.equals("PODZOL")
                || name.equals("MYCELIUM") || name.equals("MUD") || name.equals("MOSS_BLOCK");
    }

    /** Lá tự nhiên: không bị đặt bởi người chơi (persistent = false). */
    public static boolean isNaturalLeaves(Block block) {
        return isLeaves(block.getType()) && block.getBlockData() instanceof Leaves leaves && !leaves.isPersistent();
    }

    public static String key(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    /** Cây con tương ứng với loại gỗ, hoặc null nếu không có (ví dụ mangrove). */
    public static Material saplingFor(Material log) {
        return Material.matchMaterial(log.name().replace("_LOG", "_SAPLING"));
    }
}
