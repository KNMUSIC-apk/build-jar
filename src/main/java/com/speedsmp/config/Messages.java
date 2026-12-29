package com.speedsmp.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

public final class Messages {
    private final Plugin plugin;
    private volatile YamlConfiguration yaml;

    public Messages(Plugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
        InputStream bundled = plugin.getResource("messages.yml");
        if (bundled != null) {
            try (Reader reader = new InputStreamReader(bundled, StandardCharsets.UTF_8)) {
                loaded.setDefaults(YamlConfiguration.loadConfiguration(reader));
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Cannot read bundled messages.yml", e);
            }
        }
        yaml = loaded;
    }

    /** placeholders = name, value, name, value. Values are never parsed as tags. */
    public Component get(String key, String... placeholders) {
        TagResolver[] resolvers = new TagResolver[placeholders.length / 2];
        for (int i = 0; i < resolvers.length; i++) {
            resolvers[i] = Placeholder.unparsed(placeholders[i * 2], placeholders[i * 2 + 1]);
        }
        String raw = yaml.getString(key);
        return MiniMessage.miniMessage().deserialize(raw == null ? "<red>Missing message: " + key : raw, resolvers);
    }

    public void send(CommandSender receiver, String key, String... placeholders) {
        receiver.sendMessage(get(key, placeholders));
    }
}
