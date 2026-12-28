package com.randomtp.effect;

import com.destroystokyo.paper.ParticleBuilder;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/** Register as listener; call shutdown() in onDisable. */
public final class Effects implements Listener {
    private final Plugin plugin;
    private final Map<UUID, ScheduledTask> running = new ConcurrentHashMap<>();
    private final Set<Display> displays = ConcurrentHashMap.newKeySet();

    public Effects(Plugin plugin) {
        this.plugin = plugin;
    }

    /** One timeline per owner; a new one replaces the old. */
    public void play(Entity owner, int duration, int every, IntConsumer frame) {
        UUID id = owner.getUniqueId();
        stop(id);
        int[] tick = {0};
        ScheduledTask task = owner.getScheduler().runAtFixedRate(plugin, t -> {
            frame.accept(tick[0]);
            tick[0] += every;
            if (tick[0] >= duration) {
                t.cancel();
                running.remove(id, t);
            }
        }, () -> running.remove(id), 1L, every);
        if (task != null) {
            running.put(id, task);
        }
    }

    public void stop(UUID id) {
        ScheduledTask task = running.remove(id);
        if (task != null) {
            task.cancel();
        }
    }

    public TextDisplay hologram(Location at, Component text, long ticks) {
        TextDisplay hologram = at.getWorld().spawn(at, TextDisplay.class, display -> {
            display.text(text);
            display.setBillboard(Display.Billboard.CENTER);
            display.setPersistent(false);
        });
        displays.add(hologram);
        hologram.getScheduler().runDelayed(plugin, t -> {
            displays.remove(hologram);
            hologram.remove();
        }, () -> displays.remove(hologram), Math.max(1L, ticks));
        return hologram;
    }

    public static void dust(Location at, Color color) {
        new ParticleBuilder(Particle.DUST).location(at)
                .data(new Particle.DustOptions(color, 1.1f))
                .receivers(32, true).spawn();
    }

    /** For particle types that take no data. */
    public static void burst(Location at, Particle type, int count, double spread) {
        new ParticleBuilder(type).location(at).count(count).offset(spread, spread, spread)
                .extra(0.02).receivers(32, true).spawn();
    }

    public static Sound sound(String key, float volume, float pitch) {
        return Sound.sound(Key.key(key), Sound.Source.PLAYER, volume, pitch);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }

    public void shutdown() {
        running.values().forEach(ScheduledTask::cancel);
        running.clear();
        displays.forEach(Display::remove);
        displays.clear();
    }
}
