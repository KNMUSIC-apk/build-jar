package com.randomtp;

import com.randomtp.command.RtpCommand;
import com.randomtp.config.Messages;
import com.randomtp.config.Settings;
import com.randomtp.effect.Effects;
import com.randomtp.gui.MenuListener;
import com.randomtp.hook.RtpExpansion;
import com.randomtp.listener.TeleportListener;
import com.randomtp.service.RtpService;
import com.randomtp.storage.Database;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

/** Điểm vào: chỉ nối các thành phần lại với nhau. Logic nằm trong service và listener. */
public final class RandomTP extends JavaPlugin {
    private Effects effects;
    private Database database;
    private RtpService service;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        saveDefault("force-rtp.yml");
        saveDefault("messages.yml");
        Settings settings = Settings.load(this);
        Messages messages = new Messages(this, settings.prefix());
        try {
            database = Database.open(this);
        } catch (IllegalStateException e) {
            getLogger().log(Level.SEVERE, "Không mở được cơ sở dữ liệu, tắt RandomTP", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        effects = new Effects(this);
        service = new RtpService(this, settings, messages, database, effects);

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new TeleportListener(service), this);
        pm.registerEvents(new MenuListener(), this);
        pm.registerEvents(effects, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(RtpCommand.create(this, service, messages),
                        "Dịch chuyển ngẫu nhiên an toàn", List.of("randomtp", "wild")));
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            new RtpExpansion(this, service).register();
        }
        getLogger().info("RandomTP đã bật.");
    }

    @Override
    public void onDisable() {
        if (service != null) {
            service.shutdown();
        }
        if (effects != null) {
            effects.shutdown();
        }
        MenuListener.closeAll();
        if (database != null) {
            database.close();
        }
    }

    private void saveDefault(String name) {
        if (!new File(getDataFolder(), name).exists()) {
            saveResource(name, false);
        }
    }
}
