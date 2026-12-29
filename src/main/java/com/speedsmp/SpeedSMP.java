package com.speedsmp;

import com.speedsmp.command.SpeedCommand;
import com.speedsmp.config.Feature;
import com.speedsmp.config.Messages;
import com.speedsmp.config.Settings;
import com.speedsmp.gui.MenuListener;
import com.speedsmp.hook.SpeedPlaceholders;
import com.speedsmp.listener.BlockListener;
import com.speedsmp.listener.BrewListener;
import com.speedsmp.listener.EnchantListener;
import com.speedsmp.listener.PlayerListener;
import com.speedsmp.listener.SmeltListener;
import com.speedsmp.service.ChainBreaker;
import com.speedsmp.service.ContainerOwners;
import com.speedsmp.service.Features;
import com.speedsmp.service.OreDoubling;
import com.speedsmp.service.PlacedLogs;
import com.speedsmp.service.ToggleService;
import com.speedsmp.service.TreeFeller;
import com.speedsmp.service.VeinMiner;
import com.speedsmp.storage.Database;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class SpeedSMP extends JavaPlugin {

    private volatile Settings settings;
    private Messages messages;
    private Database database;
    private ToggleService toggles;
    private Features features;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        settings = Settings.load(getConfig(), getLogger());
        messages = new Messages(this);
        try {
            database = new Database(new File(getDataFolder(), "data.db"), getLogger(),
                    ToggleService.SCHEMA, PlacedLogs.SCHEMA);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Không mở được data.db, tắt SpeedSMP", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        toggles = new ToggleService(database, getLogger());
        toggles.configure(settings.persist(), settings.defaultEnabled());
        features = new Features(this::settings, toggles);

        ContainerOwners owners = new ContainerOwners();
        PlacedLogs placed = new PlacedLogs(database, getLogger());
        placed.load();
        ChainBreaker chain = new ChainBreaker(placed);
        OreDoubling doubling = new OreDoubling(this, this::settings, features);
        TreeFeller treeFeller = new TreeFeller(this, this::settings, chain, placed, messages);
        VeinMiner veinMiner = new VeinMiner(this, this::settings, chain, doubling, messages);

        PluginManager manager = getServer().getPluginManager();
        manager.registerEvents(new BlockListener(this::settings, features, chain, placed, owners, doubling,
                treeFeller, veinMiner), this);
        manager.registerEvents(new SmeltListener(this::settings, features, owners), this);
        manager.registerEvents(new BrewListener(this::settings, features, owners), this);
        manager.registerEvents(new EnchantListener(this::settings, features), this);
        manager.registerEvents(new PlayerListener(toggles, features, owners), this);
        manager.registerEvents(new MenuListener(), this);

        // Tên phụ đọc từ config; config cũ chưa có khóa này thì dùng mặc định.
        List<String> aliases = getConfig().contains("command-aliases")
                ? getConfig().getStringList("command-aliases")
                : List.of("smpboost", "speed");
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(SpeedCommand.create(this), "SpeedSMP: tính năng tăng tốc", aliases));
        if (manager.isPluginEnabled("PlaceholderAPI")) {
            new SpeedPlaceholders(this, features).register();
        }
    }

    @Override
    public void onDisable() {
        MenuListener.closeAll();
        // Chặn mọi lệnh đọc/ghi DB từ đây, rồi mới đóng DB để không gửi lệnh vào kết nối đã đóng.
        if (toggles != null) {
            toggles.shutdown();
        }
        if (database != null) {
            database.close();
        }
    }

    public Settings settings() {
        return settings;
    }

    public Messages messages() {
        return messages;
    }

    public ToggleService toggles() {
        return toggles;
    }

    public Features features() {
        return features;
    }

    /** Đọc lại config và tin nhắn từ đĩa. Tên phụ lệnh chỉ đổi sau khi khởi động lại. */
    public void reloadAll() {
        reloadConfig();
        settings = Settings.load(getConfig(), getLogger());
        messages.reload();
        toggles.configure(settings.persist(), settings.defaultEnabled());
    }

    /** Đổi công tắc global, lưu vào config.yml rồi áp dụng ngay. */
    public void setGlobal(Feature feature, boolean on) {
        getConfig().set(feature.configPath(), on);
        saveConfig();
        reloadAll();
    }
}
