package com.randomtp.service;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;

/** Một lần RTP đang chạy. Chỉ đụng vào trên luồng chính. */
final class Session {
    enum Phase { SEARCHING, WARMUP, TELEPORTING }

    final UUID playerId;
    final String worldName;
    /** Người đã gọi /rtp other, null nếu là người chơi tự RTP. */
    final CommandSender admin;
    Phase phase = Phase.SEARCHING;
    Location target;
    int secondsLeft;
    BukkitTask countdown;

    Session(UUID playerId, String worldName, CommandSender admin) {
        this.playerId = playerId;
        this.worldName = worldName;
        this.admin = admin;
    }

    void cancelCountdown() {
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
        }
    }
}
