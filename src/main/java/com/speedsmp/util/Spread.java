package com.speedsmp.util;

import java.util.List;
import java.util.function.BooleanSupplier;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Chạy một danh sách việc trên luồng chính, mỗi tick một phần, để một cây lớn không gây giật.
 * Mỗi việc trả về false để dừng cả danh sách (ví dụ người chơi đã thoát hoặc công cụ đã hỏng).
 */
public final class Spread {

    private Spread() {
    }

    public static void run(JavaPlugin plugin, List<BooleanSupplier> work, int perTick, Runnable onDone) {
        if (work.isEmpty()) {
            onDone.run();
            return;
        }
        int[] next = {0};
        BukkitTask[] handle = new BukkitTask[1];
        // Tác vụ chỉ chạy từ tick sau, nên handle[0] đã được gán trước lần chạy đầu tiên.
        handle[0] = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            int done = 0;
            while (next[0] < work.size() && done < perTick) {
                BooleanSupplier item = work.get(next[0]++);
                done++;
                if (!item.getAsBoolean()) {
                    next[0] = work.size();
                }
            }
            if (next[0] >= work.size()) {
                handle[0].cancel();
                onDone.run();
            }
        }, 1L, 1L);
    }
}
