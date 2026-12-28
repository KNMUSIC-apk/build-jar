package com.randomtp.service;

import com.randomtp.config.Messages;
import com.randomtp.config.Settings;
import com.randomtp.config.WorldSettings;
import com.randomtp.effect.Effects;
import com.randomtp.effect.RtpEffects;
import com.randomtp.hook.RegionHook;
import com.randomtp.model.BackRecord;
import com.randomtp.model.Cooldown;
import com.randomtp.storage.Database;
import com.randomtp.util.TimeText;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Điều phối RTP: kiểm tra điều kiện, warmup, dịch chuyển và thống kê.
 * Trạng thái người chơi chỉ đụng vào trên luồng chính; phần tìm vị trí chạy bất đồng bộ.
 */
public final class RtpService {
    private static final String PERM_WORLD = "randomtp.world.";

    /** Cách một lần RTP được yêu cầu. */
    private record Mode(boolean forced, CommandSender admin) {
    }

    private final JavaPlugin plugin;
    private final Messages messages;
    private final RtpEffects effects;
    private final Cooldowns cooldowns;
    private final BackService backs;
    private final RtpStats stats;
    private final Invulnerability invulnerability = new Invulnerability();
    private volatile Settings settings;
    private volatile RegionHook regions;
    private volatile SafeLocationFinder finder;

    private final Map<UUID, Session> sessions = new HashMap<>();

    public RtpService(JavaPlugin plugin, Settings settings, Messages messages, Database database, Effects effects) {
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.effects = new RtpEffects(effects);
        this.regions = detectRegions(plugin, settings);
        this.finder = new SafeLocationFinder(plugin, regions);
        this.cooldowns = new Cooldowns(database, database.loadCooldowns());
        this.backs = new BackService(plugin, database, messages,
                database.loadBacks(settings.back().ttlSeconds() * 1000L));
        this.stats = new RtpStats(database);
    }

    public Settings settings() {
        return settings;
    }

    /** Đọc lại config và dò lại plugin vùng bảo vệ, để đổi cấu hình có hiệu lực ngay. */
    public void reload() {
        plugin.reloadConfig();
        settings = Settings.load(plugin);
        messages.reload(settings.prefix());
        regions = detectRegions(plugin, settings);
        finder = new SafeLocationFinder(plugin, regions);
    }

    private static RegionHook detectRegions(JavaPlugin plugin, Settings settings) {
        return settings.teleport().skipProtectedRegions() ? RegionHook.detect(plugin) : null;
    }

    public void shutdown() {
        for (Session s : sessions.values()) {
            s.cancelCountdown();
            effects.stop(s.playerId);
        }
        sessions.clear();
    }

    // ---- Yêu cầu từ lệnh, GUI, admin ----

    public void request(Player player, String worldName) {
        attempt(player, worldName, new Mode(false, null));
    }

    public void cancel(Player player) {
        if (!cancelSession(player.getUniqueId(), "rtp-cancelled-user")) {
            send(player, "rtp-not-running");
        }
    }

    public void back(Player player) {
        if (sessions.containsKey(player.getUniqueId())) {
            send(player, "rtp-already-running");
            return;
        }
        backs.back(player, settings);
    }

    /** /rtp other: admin RTP người khác theo force-rtp.yml. */
    public void force(CommandSender admin, Player target, String worldArg) {
        String configured = settings.force().defaultWorld();
        String auto = target.getWorld().getName();
        String world = worldArg != null ? worldArg : "auto".equalsIgnoreCase(configured) ? auto : configured;
        attempt(target, world, new Mode(true, admin));
    }

    private void attempt(Player player, String worldName, Mode mode) {
        Settings cfg = settings;
        UUID id = player.getUniqueId();
        if (sessions.containsKey(id)) {
            send(player, "rtp-already-running");
            return;
        }
        if (player.isInsideVehicle()) {
            send(player, "rtp-leave-vehicle");
            return;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            send(player, "rtp-world-not-found", Placeholder.unparsed("world", worldName));
            return;
        }
        WorldSettings ws = cfg.worlds().get(worldName);
        if (ws == null || !ws.enabled()) {
            send(player, "rtp-world-disabled");
            return;
        }
        boolean skipPermission = mode.forced() && cfg.force().bypassPermission();
        if (!skipPermission && !allowed(player, PERM_WORLD + worldName)) {
            send(player, "rtp-no-permission-world");
            return;
        }
        boolean skipCooldown = player.hasPermission("randomtp.bypass.cooldown")
                || (mode.forced() && cfg.force().bypassCooldown());
        long left = skipCooldown ? 0 : cooldowns.leftMillis(player, ws, cfg);
        if (left > 0) {
            send(player, "rtp-cooldown", Placeholder.unparsed("time", TimeText.format(TimeText.ceilSeconds(left))));
            return;
        }
        Location center = new Location(world, ws.centerX() + 0.5, 64, ws.centerZ() + 0.5);
        if (!world.getWorldBorder().isInside(center)) {
            send(player, "rtp-center-outside-border");
            plugin.getLogger().warning("Tâm RTP của " + worldName + " nằm ngoài world border, RTP bị bỏ qua.");
            return;
        }
        start(player, world, ws, mode.admin());
    }

    // ---- Tìm vị trí, warmup, dịch chuyển ----

    private void start(Player player, World world, WorldSettings ws, CommandSender admin) {
        UUID id = player.getUniqueId();
        Session session = new Session(id, world.getName(), admin);
        sessions.put(id, session);
        send(player, "rtp-start-search");
        finder.find(world, ws, settings.teleport())
                .whenComplete((loc, err) -> Bukkit.getScheduler().runTask(plugin, () -> onFound(session, loc, err)));
    }

    private void onFound(Session s, Location loc, Throwable err) {
        if (sessions.get(s.playerId) != s) {
            return;
        }
        if (err != null) {
            plugin.getLogger().log(Level.WARNING, "Tìm vị trí RTP lỗi", err);
        }
        Player player = Bukkit.getPlayer(s.playerId);
        if (player == null) {
            sessions.remove(s.playerId, s);
            return;
        }
        WorldSettings ws = settings.worlds().get(s.worldName);
        if (loc == null || err != null || ws == null) {
            fail(s, "rtp-fail");
            return;
        }
        s.target = loc;
        int warmup = ws.warmupSeconds();
        if (warmup <= 0) {
            teleport(player, s);
            return;
        }
        s.phase = Session.Phase.WARMUP;
        s.secondsLeft = warmup;
        send(player, "rtp-warmup", Placeholder.unparsed("seconds", String.valueOf(warmup)));
        if (settings.teleport().successParticles()) {
            effects.warmup(player, player.getLocation(), warmup * 20);
        }
        // Paper 1.21.4: runTaskTimer(Consumer) trả void — giữ handle qua tham số task.
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            s.countdown = task;
            tickWarmup(s);
        }, 20L, 20L);
    }

    private void tickWarmup(Session s) {
        Player player = Bukkit.getPlayer(s.playerId);
        if (sessions.get(s.playerId) != s || player == null) {
            s.cancelCountdown();
            sessions.remove(s.playerId, s);
            return;
        }
        s.secondsLeft--;
        if (s.secondsLeft > 0) {
            player.sendActionBar(messages.text("rtp-warmup-tick",
                    Placeholder.unparsed("seconds", String.valueOf(s.secondsLeft))));
            return;
        }
        s.cancelCountdown();
        teleport(player, s);
    }

    private void teleport(Player player, Session s) {
        s.phase = Session.Phase.TELEPORTING;
        s.cancelCountdown();
        effects.stop(s.playerId);
        Location from = player.getLocation();
        player.teleportAsync(s.target).whenComplete((ok, err) ->
                Bukkit.getScheduler().runTask(plugin, () ->
                        onTeleported(s, from, Boolean.TRUE.equals(ok) && err == null)));
    }

    private void onTeleported(Session s, Location from, boolean ok) {
        sessions.remove(s.playerId, s);
        Player player = Bukkit.getPlayer(s.playerId);
        if (!ok) {
            stats.record(s.worldName, false);
            if (player != null) {
                send(player, "rtp-teleport-fail");
            }
            return;
        }
        Settings cfg = settings;
        long now = System.currentTimeMillis();
        cooldowns.record(s.playerId, s.worldName, now);
        if (cfg.back().enabled()) {
            backs.remember(s.playerId, new BackRecord(from.getWorld().getName(), from.getX(), from.getY(),
                    from.getZ(), from.getYaw(), from.getPitch(), now));
        }
        invulnerability.grant(s.playerId, cfg.teleport().invulnerabilitySeconds());
        stats.record(s.worldName, true);
        Location to = s.target;
        if (player != null) {
            player.sendMessage(messages.line("rtp-success", Placeholder.unparsed("world", s.worldName),
                    Placeholder.unparsed("x", String.valueOf(to.getBlockX())),
                    Placeholder.unparsed("y", String.valueOf(to.getBlockY())),
                    Placeholder.unparsed("z", String.valueOf(to.getBlockZ()))));
            effects.arrive(player, to, cfg.teleport().successSound());
        }
        if (s.admin != null) {
            String name = player != null ? player.getName() : s.playerId.toString();
            s.admin.sendMessage(messages.line("rtp-other-success", Placeholder.unparsed("player", name),
                    Placeholder.unparsed("world", s.worldName)));
        }
    }

    /** Tìm vị trí thất bại: ghi hồi chiêu ngắn để người chơi không spam lại ngay. */
    private void fail(Session s, String key) {
        sessions.remove(s.playerId, s);
        effects.stop(s.playerId);
        stats.record(s.worldName, false);
        cooldowns.recordFailure(s.playerId, System.currentTimeMillis(), settings.cooldown().failSeconds());
        Player player = Bukkit.getPlayer(s.playerId);
        if (player != null) {
            send(player, key);
            effects.fail(player, settings.teleport().failSound());
        }
    }

    private boolean cancelSession(UUID id, String messageKey) {
        Session s = sessions.get(id);
        if (s == null || s.phase == Session.Phase.TELEPORTING) {
            return false;
        }
        sessions.remove(id);
        s.cancelCountdown();
        effects.stop(id);
        Player player = Bukkit.getPlayer(id);
        if (player != null && messageKey != null) {
            send(player, messageKey);
        }
        return true;
    }

    // ---- Sự kiện từ listener ----

    public void onMove(Player player) {
        Session s = sessions.get(player.getUniqueId());
        boolean warming = s != null && s.phase == Session.Phase.WARMUP;
        if (warming && settings.teleport().cancelOnMove()) cancelSession(player.getUniqueId(), "rtp-cancelled-move");
    }

    public void onDamage(Player player, DamageCause cause) {
        Session s = sessions.get(player.getUniqueId());
        Settings.Teleport tp = settings.teleport();
        boolean counts = !tp.ignoredDamage().contains(cause);
        if (s != null && s.phase == Session.Phase.WARMUP && tp.cancelOnDamage() && counts) {
            cancelSession(player.getUniqueId(), "rtp-cancelled-damage");
        }
    }

    public void onWorldChange(Player player) {
        Session s = sessions.get(player.getUniqueId());
        if (s != null && s.phase == Session.Phase.WARMUP) cancelSession(player.getUniqueId(), "rtp-cancelled-world");
    }

    public void onQuit(UUID id) {
        cancelSession(id, null);
    }

    public boolean isInvulnerable(UUID id) {
        return invulnerability.isActive(id);
    }

    // ---- Tiện ích cho lệnh, GUI, placeholder ----

    public boolean allowed(Player player, String node) {
        return !player.isPermissionSet(node) || player.hasPermission(node);
    }

    public Cooldown lastRtp(UUID id) {
        return cooldowns.last(id);
    }

    public long remainingSeconds(UUID id) {
        Player player = Bukkit.getPlayer(id);
        if (player == null) {
            return 0;
        }
        WorldSettings ws = settings.worlds().get(player.getWorld().getName());
        return TimeText.ceilSeconds(cooldowns.leftMillis(player, ws, settings));
    }

    public String cooldownText(Player player) {
        WorldSettings ws = settings.worlds().get(player.getWorld().getName());
        return TimeText.format(TimeText.ceilSeconds(cooldowns.leftMillis(player, ws, settings)));
    }

    /** Thống kê trong phiên: world -> [thành công, thất bại]. */
    public Map<String, int[]> stats() {
        return stats.snapshot();
    }

    private void send(Player player, String key, TagResolver... resolvers) {
        player.sendMessage(messages.line(key, resolvers));
    }
}
