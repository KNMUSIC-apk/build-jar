package com.speedsmp.service;

import com.speedsmp.storage.Database;
import com.speedsmp.util.Blocks;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.block.Block;

/**
 * Gỗ do người chơi đặt, lưu trong data.db để khởi động lại server vẫn nhớ.
 * Đọc trong bộ nhớ, ghi xuống đĩa qua luồng ghi của Database theo đúng thứ tự gọi.
 * Tới khi nạp xong ({@link #ready()}), TreeFeller không chặt gì vì chưa biết gỗ nào do người chơi đặt.
 */
public final class PlacedLogs {

    public static final String SCHEMA = "CREATE TABLE IF NOT EXISTS placed_logs(block_key TEXT PRIMARY KEY)";

    private static final String INSERT = "INSERT OR IGNORE INTO placed_logs(block_key) VALUES(?)";
    private static final String DELETE = "DELETE FROM placed_logs WHERE block_key = ?";
    private static final String SELECT = "SELECT block_key FROM placed_logs";

    private final Database database;
    private final Logger logger;
    private final Set<String> keys = ConcurrentHashMap.newKeySet();
    private volatile boolean ready;

    public PlacedLogs(Database database, Logger logger) {
        this.database = database;
        this.logger = logger;
    }

    /** Nạp danh sách từ đĩa trên luồng ghi. Lỗi thì ready vẫn false và cây theo gỗ đặt tay bị tắt. */
    public void load() {
        try {
            database.submit(connection -> {
                try (PreparedStatement statement = connection.prepareStatement(SELECT);
                     ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        keys.add(result.getString(1));
                    }
                }
                return null;
            }).whenComplete((ignored, error) -> {
                if (error != null) {
                    logger.log(Level.SEVERE, "Không đọc được placed_logs; tạm tắt chặt cây cho đến khi khởi động lại", error);
                } else {
                    ready = true;
                }
            });
        } catch (RejectedExecutionException error) {
            logger.log(Level.SEVERE, "Không đọc được placed_logs vì server đang tắt", error);
        }
    }

    public boolean ready() {
        return ready;
    }

    public void add(Block block) {
        String key = Blocks.key(block);
        if (keys.add(key)) {
            write(INSERT, key);
        }
    }

    public boolean contains(Block block) {
        return keys.contains(Blocks.key(block));
    }

    public void forget(Block block) {
        String key = Blocks.key(block);
        if (keys.remove(key)) {
            write(DELETE, key);
        }
    }

    private void write(String sql, String key) {
        try {
            database.update(sql, key).exceptionally(error -> {
                logger.log(Level.WARNING, "Không ghi được placed_logs vào data.db", error);
                return null;
            });
        } catch (RejectedExecutionException error) {
            logger.log(Level.WARNING, "Bỏ qua ghi placed_logs vì đang đóng server", error);
        }
    }
}
