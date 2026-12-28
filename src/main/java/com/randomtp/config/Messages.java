package com.randomtp.config;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** Thông báo từ messages.yml. Key thiếu thì lấy mặc định trong jar. */
public final class Messages {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final JavaPlugin plugin;
    private volatile YamlConfiguration yaml;
    private volatile String prefix = "";

    public Messages(JavaPlugin plugin, String prefix) {
        this.plugin = plugin;
        reload(prefix);
    }

    public void reload(String newPrefix) {
        this.prefix = newPrefix;
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "messages.yml"));
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    loaded.setDefaults(YamlConfiguration.loadConfiguration(reader));
                }
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Không đọc được messages.yml mặc định", e);
        }
        this.yaml = loaded;
    }

    /** Có tiền tố, dùng cho tin nhắn chat. */
    public Component line(String key, TagResolver... resolvers) {
        return MM.deserialize(prefix + raw(key), resolvers);
    }

    /** Không tiền tố, dùng cho action bar, GUI và các nơi khác. */
    public Component text(String key, TagResolver... resolvers) {
        return MM.deserialize(raw(key), resolvers);
    }

    public String raw(String key) {
        return yaml.getString(key, "<red>Thiếu thông báo: " + key + "</red>");
    }
}
