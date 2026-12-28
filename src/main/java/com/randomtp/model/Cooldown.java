package com.randomtp.model;

/** Lần RTP thành công gần nhất của một người chơi (epoch millis). */
public record Cooldown(long lastRtpMillis, String world) {
}
