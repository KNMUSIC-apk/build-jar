package com.speedsmp.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Tìm khối liên thông (26 hướng) trong một hình hộp quanh điểm bắt đầu. Không dùng API Bukkit nên có thể kiểm thử riêng. */
public final class Flood {

    @FunctionalInterface
    public interface Match {
        boolean test(int x, int y, int z);
    }

    private Flood() {
    }

    /** Trả về các ô liên thông, ô bắt đầu luôn ở đầu danh sách (không kiểm tra lại). */
    public static List<int[]> collect(int sx, int sy, int sz, int reachXz, int reachY, int limit, Match match) {
        List<int[]> out = new ArrayList<>();
        if (limit <= 0) {
            return out;
        }
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{sx, sy, sz});
        seen.add(pack(sx, sy, sz));
        while (!queue.isEmpty() && out.size() < limit) {
            int[] cell = queue.poll();
            out.add(cell);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        int x = cell[0] + dx;
                        int y = cell[1] + dy;
                        int z = cell[2] + dz;
                        if (Math.abs(x - sx) > reachXz || Math.abs(z - sz) > reachXz || Math.abs(y - sy) > reachY) {
                            continue;
                        }
                        if (!seen.add(pack(x, y, z))) {
                            continue;
                        }
                        if (match.test(x, y, z)) {
                            queue.add(new int[]{x, y, z});
                        }
                    }
                }
            }
        }
        return out;
    }

    static long pack(int x, int y, int z) {
        return ((x + (1L << 25)) << 38) | ((z + (1L << 25)) << 12) | (y + 2048L);
    }
}
