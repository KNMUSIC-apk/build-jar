package com.speedsmp.config;

import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

/** Cấu hình đã đọc và kiểm tra. Tạo lại khi /speedsmp reload. */
public record Settings(
        boolean defaultEnabled,
        boolean persist,
        boolean smeltEnabled,
        int smeltCookTicks,
        Set<Material> smeltApply,
        boolean brewEnabled,
        int brewTicks,
        boolean doubleEnabled,
        double doubleBase,
        double doublePerFortune,
        boolean doubleOnVein,
        boolean doubleSilkDisables,
        boolean treeEnabled,
        boolean treeRequireAxe,
        Activation treeActivation,
        int treeMaxBlocks,
        boolean treeReplant,
        boolean treeFastLeaf,
        boolean treeRespectProtection,
        boolean treeNaturalLeaves,
        boolean treeTrackPlaced,
        boolean treeRequireGround,
        boolean veinEnabled,
        int veinRadius,
        int veinMaxBlocks,
        boolean veinDoubling,
        boolean veinRequirePickaxe,
        boolean veinRespectProtection,
        boolean enchantEnabled,
        int enchantXpCost,
        Set<String> enchantWorlds) {

    public enum Activation { ALWAYS, SNEAK, STAND }

    public static Settings load(FileConfiguration cfg, Logger logger) {
        ConfigReader r = new ConfigReader(cfg, logger);
        Set<Material> smeltApply = new HashSet<>();
        for (String name : cfg.getStringList("smelting.apply-to")) {
            Material material = Material.matchMaterial(name);
            if (material != null && material.isBlock()) {
                smeltApply.add(material);
            } else {
                logger.warning("smelting.apply-to: không hiểu '" + name + "'");
            }
        }
        return new Settings(
                r.boolValue("toggles.default-enabled", true),
                r.boolValue("toggles.persist", true),
                r.boolValue("smelting.enabled", true),
                Math.max(1, (int) Math.round(20 * r.doubleInRange("smelting.seconds-per-item", 1.0, 0.05, 60.0))),
                smeltApply,
                r.boolValue("brewing.enabled", true),
                r.intInRange("brewing.ticks-per-brew", 10, 1, 400),
                r.boolValue("ore-doubling.enabled", true),
                r.doubleInRange("ore-doubling.base-chance", 0.25, 0.0, 1.0),
                r.doubleInRange("ore-doubling.chance-per-fortune", 0.10, 0.0, 1.0),
                r.boolValue("ore-doubling.apply-to-veinminer", true),
                r.boolValue("ore-doubling.silk-touch-disables", true),
                r.boolValue("treefell.enabled", true),
                r.boolValue("treefell.require-axe", true),
                r.enumValue("treefell.activation", Activation.ALWAYS),
                r.intInRange("treefell.max-blocks", 256, 1, 1024),
                r.boolValue("treefell.replant-sapling", true),
                r.boolValue("treefell.fast-leaf-decay", true),
                r.boolValue("treefell.respect-protection", true),
                r.boolValue("treefell.require-natural-leaves", true),
                r.boolValue("treefell.track-player-placed-logs", true),
                r.boolValue("treefell.require-ground", true),
                r.boolValue("veinminer.enabled", true),
                r.intInRange("veinminer.radius", 4, 1, 8),
                r.intInRange("veinminer.max-blocks", 64, 1, 512),
                r.boolValue("veinminer.apply-doubling", true),
                r.boolValue("veinminer.require-pickaxe", true),
                r.boolValue("veinminer.respect-protection", true),
                r.boolValue("enchanting.enabled", true),
                r.intInRange("enchanting.xp-cost", 5, 0, 100),
                new HashSet<>(cfg.getStringList("enchanting.worlds")));
    }

    /** Công tắc global của tính năng trong config. */
    public boolean globalOn(Feature feature) {
        return switch (feature) {
            case SMELT -> smeltEnabled;
            case BREW -> brewEnabled;
            case DOUBLEDROP -> doubleEnabled;
            case TREEFELL -> treeEnabled;
            case VEINMINER -> veinEnabled;
            case ENCHANT -> enchantEnabled;
        };
    }

    public boolean enchantWorldAllowed(String world) {
        return enchantWorlds.isEmpty() || enchantWorlds.contains(world);
    }
}
