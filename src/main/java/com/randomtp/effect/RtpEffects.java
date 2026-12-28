package com.randomtp.effect;

import java.util.UUID;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/** Hiệu ứng riêng của RTP, dựng trên Effects và Shapes. Chỉ là phần trình diễn, không quyết định kết quả. */
public final class RtpEffects {
    private final Effects effects;

    public RtpEffects(Effects effects) {
        this.effects = effects;
    }

    /** Vòng xoắn tím quanh điểm đứng khi đang chờ warmup. */
    public void warmup(Player player, Location base, int ticks) {
        effects.play(player, ticks, 2, tick -> Effects.dust(Shapes.helix(base, 0.9, tick), Color.PURPLE));
    }

    public void stop(UUID playerId) {
        effects.stop(playerId);
    }

    /** Hạt portal và âm thanh khi đến nơi. */
    public void arrive(Player player, Location at, Key sound) {
        Effects.burst(at, Particle.PORTAL, 40, 0.5);
        player.playSound(Effects.sound(sound.asString(), 1f, 1f));
    }

    public void fail(Player player, Key sound) {
        player.playSound(Effects.sound(sound.asString(), 1f, 1f));
    }
}
