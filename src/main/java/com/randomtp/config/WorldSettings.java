package com.randomtp.config;

import java.util.Set;

/** Cấu hình RTP của một thế giới, đã kiểm tra hợp lệ khi load. */
public record WorldSettings(
        String name,
        boolean enabled,
        int centerX,
        int centerZ,
        int minRadius,
        int maxRadius,
        Shape shape,
        int minY,
        int maxY,
        int attempts,
        int cooldownSeconds,
        int warmupSeconds,
        Set<String> blockedBiomes,
        Set<String> allowedBiomes,
        boolean generateChunks) {
}
