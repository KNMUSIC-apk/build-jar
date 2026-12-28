package com.randomtp.config;

import java.io.File;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import net.kyori.adventure.key.Key;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.java.JavaPlugin;

/** Cấu hình đã đọc và kiểm tra từ config.yml và force-rtp.yml. Bất biến; reload tạo bản mới. */
public record Settings(
        String prefix,
        Teleport teleport,
        Back back,
        Cooldown cooldown,
        Gui gui,
        ForceRtp force,
        Map<String, WorldSettings> worlds) {

    public record Search(int attempts, int minY, int maxY, int radiusPadding, int avoidPlayersRadius,
                         Set<Material> unsafeBlocks, Set<Material> unsafeBelow) {
    }

    public record Teleport(int warmupSeconds, boolean cancelOnMove, boolean cancelOnDamage,
                           Set<DamageCause> ignoredDamage, int invulnerabilitySeconds, boolean successParticles,
                           Key successSound, Key failSound, boolean respectWorldBorder,
                           boolean skipProtectedRegions, Search search) {
    }

    public record Back(boolean enabled, int ttlSeconds, int cooldownSeconds) {
    }

    public record Cooldown(int defaultSeconds, boolean tiered, int failSeconds) {
    }

    public record GuiButton(int slot, Material material, String name, List<String> lore) {
    }

    public record Gui(boolean enabled, String title, int size, Material fill, Map<String, GuiButton> buttons) {
    }

    public record ForceRtp(String defaultWorld, boolean bypassCooldown, boolean bypassPermission) {
    }

    public static Settings load(JavaPlugin plugin) {
        ConfigurationSection root = plugin.getConfig();
        Logger log = plugin.getLogger();

        ConfigurationSection tp = section(root, "teleport");
        ConfigurationSection se = section(tp, "search");
        Search search = new Search(
                se.getInt("attempts", 25), se.getInt("min-y", 60), se.getInt("max-y", 120),
                se.getInt("radius-padding", 2), se.getInt("avoid-players-radius", 0),
                materials(se.getStringList("unsafe-blocks"), log),
                materials(se.getStringList("unsafe-below"), log));
        Teleport teleport = new Teleport(
                tp.getInt("warmup-seconds", 3),
                tp.getBoolean("cancel-on-move", true),
                tp.getBoolean("cancel-on-damage", true),
                causes(tp.getStringList("ignored-damage-causes"), log),
                tp.getInt("invulnerability-seconds", 3),
                tp.getBoolean("success-particles", true),
                key(tp.getString("success-sound"), "entity.enderman.teleport", log),
                key(tp.getString("fail-sound"), "block.note_block.bass", log),
                tp.getBoolean("respect-world-border", true),
                tp.getBoolean("skip-protected-regions", true),
                search);

        ConfigurationSection bk = section(root, "back");
        Back back = new Back(bk.getBoolean("enabled", true), bk.getInt("ttl-seconds", 60),
                bk.getInt("cooldown-seconds", 0));

        ConfigurationSection cd = section(root, "cooldown");
        Cooldown cooldown = new Cooldown(cd.getInt("default-seconds", 300), cd.getBoolean("tiered", true),
                cd.getInt("fail-seconds", 5));

        Gui gui = loadGui(section(root, "gui"), log);

        YamlConfiguration forceFile = YamlConfiguration.loadConfiguration(
                new File(plugin.getDataFolder(), "force-rtp.yml"));
        ForceRtp force = new ForceRtp(
                forceFile.getString("default-world", "auto"),
                forceFile.getBoolean("bypass.cooldown", true),
                forceFile.getBoolean("bypass.permission", true));

        Map<String, WorldSettings> worlds = new HashMap<>();
        ConfigurationSection worldsSec = section(root, "worlds");
        for (String name : worldsSec.getKeys(false)) {
            worlds.put(name, loadWorld(name, section(worldsSec, name), teleport, cooldown, log));
        }

        return new Settings(root.getString("general.prefix", ""), teleport, back, cooldown, gui, force,
                Map.copyOf(worlds));
    }

    private static WorldSettings loadWorld(String name, ConfigurationSection sec, Teleport teleport,
                                           Cooldown cooldown, Logger log) {
        Search s = teleport.search();
        int min = sec.getInt("min-radius", 500);
        int max = sec.getInt("max-radius", 5000);
        int minY = sec.getInt("min-y", s.minY());
        int maxY = sec.getInt("max-y", s.maxY());
        boolean enabled = sec.getBoolean("enabled", true);
        if (min < 0) {
            enabled = false;
            log.warning("Thế giới " + name + " có min-radius < 0, RTP bị tắt.");
        }
        if (min >= max) {
            enabled = false;
            log.warning("Thế giới " + name + " có min-radius >= max-radius, RTP bị tắt.");
        }
        if (minY > maxY) {
            enabled = false;
            log.warning("Thế giới " + name + " có min-y > max-y, RTP bị tắt.");
        }
        return new WorldSettings(
                name, enabled,
                sec.getInt("center-x", 0), sec.getInt("center-z", 0),
                min, max, shape(sec.getString("shape"), name, log),
                minY, maxY,
                sec.getInt("attempts", s.attempts()),
                sec.getInt("cooldown-seconds", cooldown.defaultSeconds()),
                sec.getInt("warmup-seconds", teleport.warmupSeconds()),
                upper(sec.getStringList("blocked-biomes")),
                upper(sec.getStringList("allowed-biomes")),
                sec.getBoolean("generate-chunks", false));
    }

    private static Gui loadGui(ConfigurationSection gui, Logger log) {
        Map<String, GuiButton> buttons = new HashMap<>();
        ConfigurationSection worlds = section(gui, "worlds");
        for (String name : worlds.getKeys(false)) {
            ConfigurationSection w = section(worlds, name);
            buttons.put(name, new GuiButton(
                    w.getInt("slot", 0),
                    material(w.getString("material"), Material.BARRIER, log),
                    w.getString("name", name),
                    w.getStringList("lore")));
        }
        int rows = Math.clamp(gui.getInt("size", 27) / 9, 1, 6);
        return new Gui(gui.getBoolean("enabled", true), gui.getString("title", "Chọn thế giới"),
                rows * 9, material(gui.getString("fill-empty-with"), Material.GRAY_STAINED_GLASS_PANE, log),
                Map.copyOf(buttons));
    }

    private static ConfigurationSection section(ConfigurationSection parent, String key) {
        ConfigurationSection child = parent.getConfigurationSection(key);
        return child != null ? child : new YamlConfiguration();
    }

    private static Set<Material> materials(List<String> names, Logger log) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String name : names) {
            Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (m == null) {
                log.warning("Không nhận ra vật liệu: " + name);
            } else {
                out.add(m);
            }
        }
        return out;
    }

    private static Set<DamageCause> causes(List<String> names, Logger log) {
        Set<DamageCause> out = EnumSet.noneOf(DamageCause.class);
        for (String name : names) {
            try {
                out.add(DamageCause.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                log.warning("Không nhận ra nguyên nhân sát thương: " + name);
            }
        }
        return out;
    }

    private static Material material(String name, Material fallback, Logger log) {
        if (name == null) {
            return fallback;
        }
        Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        if (m == null) {
            log.warning("Không nhận ra vật liệu " + name + ", dùng " + fallback.name());
            return fallback;
        }
        return m;
    }

    private static Key key(String raw, String fallback, Logger log) {
        try {
            return Key.key(raw == null ? fallback : raw);
        } catch (IllegalArgumentException e) {
            log.warning("Khóa âm thanh không hợp lệ: " + raw + ", dùng " + fallback);
            return Key.key(fallback);
        }
    }

    private static Shape shape(String raw, String world, Logger log) {
        if (raw == null) {
            return Shape.CIRCLE;
        }
        try {
            return Shape.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning("Thế giới " + world + ": shape không hợp lệ " + raw + ", dùng CIRCLE");
            return Shape.CIRCLE;
        }
    }

    private static Set<String> upper(List<String> values) {
        Set<String> out = new HashSet<>();
        for (String v : values) {
            out.add(v.toUpperCase(Locale.ROOT));
        }
        return Set.copyOf(out);
    }
}
