package com.randomtp.model;

/** Vị trí trước khi RTP, dùng cho /rtp back trong TTL. */
public record BackRecord(String world, double x, double y, double z, float yaw, float pitch, long createdAtMillis) {
}
