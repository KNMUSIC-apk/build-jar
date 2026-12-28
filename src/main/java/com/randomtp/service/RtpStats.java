package com.randomtp.service;

import com.randomtp.storage.Database;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Đếm thành công và thất bại theo thế giới trong phiên; đồng thời ghi tổng tích lũy vào Database. */
final class RtpStats {
    private final Map<String, int[]> counts = new ConcurrentHashMap<>();
    private final Database database;

    RtpStats(Database database) {
        this.database = database;
    }

    void record(String world, boolean success) {
        counts.computeIfAbsent(world, k -> new int[2])[success ? 0 : 1]++;
        database.recordStat(world, success);
    }

    /** world -> [thành công, thất bại] */
    Map<String, int[]> snapshot() {
        return counts;
    }
}
