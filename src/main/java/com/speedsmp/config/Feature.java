package com.speedsmp.config;

import java.util.Locale;

/** Các tính năng SpeedSMP. key là tên dùng trong lệnh, configPath trỏ tới công tắc global. */
public enum Feature {
    SMELT("smelt", "Nung nhanh", "Nung 1 vật phẩm mỗi giây", "smelting.enabled", null),
    BREW("brew", "Pha thuốc nhanh", "Pha thuốc trong 0,5 giây", "brewing.enabled", null),
    DOUBLEDROP("doubledrop", "Nhân đôi quặng", "Cơ hội nhân đôi quặng theo Fortune", "ore-doubling.enabled", null),
    TREEFELL("treefell", "Chặt cả cây", "Chặt cả cây chỉ với một cú đốn", "treefell.enabled", "speedsmp.treefell"),
    VEINMINER("veinminer", "Đào cả mạch", "Đào cả mạch quặng cùng loại", "veinminer.enabled", "speedsmp.veinminer"),
    ENCHANT("enchant", "Enchant dễ", "Enchant chỉ tốn 5 cấp kinh nghiệm", "enchanting.enabled", "speedsmp.enchant");

    private final String key;
    private final String label;
    private final String description;
    private final String configPath;
    private final String permission;

    Feature(String key, String label, String description, String configPath, String permission) {
        this.key = key;
        this.label = label;
        this.description = description;
        this.configPath = configPath;
        this.permission = permission;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public String configPath() {
        return configPath;
    }

    /** Quyền riêng của tính năng, hoặc null nếu ai cũng dùng được. */
    public String permission() {
        return permission;
    }

    /** Trả về tính năng khớp với tên đã gõ, hoặc null nếu không có. */
    public static Feature parse(String raw) {
        if (raw == null) {
            return null;
        }
        String wanted = raw.toLowerCase(Locale.ROOT);
        for (Feature feature : values()) {
            if (feature.key.equals(wanted)) {
                return feature;
            }
        }
        return null;
    }
}
