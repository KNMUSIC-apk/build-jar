package com.randomtp.storage;

import com.randomtp.model.BackRecord;
import com.randomtp.model.Cooldown;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * SQLite của một server. Mọi thao tác chạy trên một luồng ghi duy nhất,
 * Connection chỉ được dùng trên luồng đó.
 */
public final class Database implements AutoCloseable {
    private static final String CREATE_COOLDOWNS = """
            CREATE TABLE IF NOT EXISTS cooldowns(
                player_uuid TEXT PRIMARY KEY, last_rtp INTEGER NOT NULL, last_world TEXT NOT NULL)""";
    private static final String CREATE_BACKS = """
            CREATE TABLE IF NOT EXISTS back_locations(
                player_uuid TEXT PRIMARY KEY, world TEXT NOT NULL, x REAL NOT NULL, y REAL NOT NULL,
                z REAL NOT NULL, yaw REAL NOT NULL, pitch REAL NOT NULL, created_at INTEGER NOT NULL,
                used INTEGER NOT NULL DEFAULT 0)""";
    private static final String CREATE_STATS = """
            CREATE TABLE IF NOT EXISTS stats(
                world TEXT PRIMARY KEY, success INTEGER NOT NULL DEFAULT 0, fail INTEGER NOT NULL DEFAULT 0)""";
    private static final String UPSERT_COOLDOWN = """
            INSERT INTO cooldowns(player_uuid, last_rtp, last_world) VALUES(?, ?, ?)
            ON CONFLICT(player_uuid) DO UPDATE SET last_rtp = excluded.last_rtp, last_world = excluded.last_world""";
    private static final String UPSERT_BACK = """
            INSERT INTO back_locations(player_uuid, world, x, y, z, yaw, pitch, created_at, used)
            VALUES(?, ?, ?, ?, ?, ?, ?, ?, 0)
            ON CONFLICT(player_uuid) DO UPDATE SET world = excluded.world, x = excluded.x, y = excluded.y,
                z = excluded.z, yaw = excluded.yaw, pitch = excluded.pitch, created_at = excluded.created_at, used = 0""";
    private static final String UPSERT_STAT = """
            INSERT INTO stats(world, success, fail) VALUES(?, ?, ?)
            ON CONFLICT(world) DO UPDATE SET success = success + excluded.success, fail = fail + excluded.fail""";

    private final Logger logger;
    private final File file;
    private final ExecutorService writer;
    private Connection connection;

    private interface Sql {
        void run() throws SQLException;
    }

    private Database(JavaPlugin plugin) {
        this.logger = plugin.getLogger();
        this.file = new File(plugin.getDataFolder(), "data.db");
        // Một luồng duy nhất để ghi SQLite đúng thứ tự; Tasks.async không đảm bảo thứ tự.
        this.writer = Executors.newSingleThreadExecutor();
    }

    /** Mở hoặc tạo data.db. Ném lỗi nếu không mở được; plugin nên tự tắt. */
    public static Database open(JavaPlugin plugin) {
        Database db = new Database(plugin);
        try {
            db.writer.submit(() -> {
                db.connect();
                return null;
            }).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            db.writer.shutdownNow();
            throw new IllegalStateException("Bị ngắt khi mở data.db", e);
        } catch (ExecutionException e) {
            db.writer.shutdownNow();
            throw new IllegalStateException("Không mở được data.db", e.getCause());
        }
        return db;
    }

    private void connect() throws SQLException {
        if (!file.getParentFile().isDirectory() && !file.getParentFile().mkdirs()) {
            throw new SQLException("Không tạo được thư mục " + file.getParent());
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("Thiếu driver SQLite (libraries trong plugin.yml)", e);
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.execute(CREATE_COOLDOWNS);
            st.execute(CREATE_BACKS);
            st.execute(CREATE_STATS);
        }
    }

    /** Đọc toàn bộ hồi chiêu. Gọi khi bật plugin. */
    public Map<UUID, Cooldown> loadCooldowns() {
        return call(() -> {
            Map<UUID, Cooldown> out = new HashMap<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT player_uuid, last_rtp, last_world FROM cooldowns");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(UUID.fromString(rs.getString(1)), new Cooldown(rs.getLong(2), rs.getString(3)));
                }
            }
            return out;
        }, Map.of());
    }

    /** Xóa vị trí quay lại đã quá TTL, rồi đọc các bản ghi còn hiệu lực. */
    public Map<UUID, BackRecord> loadBacks(long ttlMillis) {
        return call(() -> {
            long cutoff = System.currentTimeMillis() - ttlMillis;
            try (PreparedStatement del = connection.prepareStatement(
                    "DELETE FROM back_locations WHERE created_at < ?")) {
                del.setLong(1, cutoff);
                del.executeUpdate();
            }
            Map<UUID, BackRecord> out = new HashMap<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT player_uuid, world, x, y, z, yaw, pitch, created_at FROM back_locations WHERE used = 0");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(UUID.fromString(rs.getString(1)), new BackRecord(rs.getString(2),
                            rs.getDouble(3), rs.getDouble(4), rs.getDouble(5),
                            rs.getFloat(6), rs.getFloat(7), rs.getLong(8)));
                }
            }
            return out;
        }, Map.of());
    }

    public void saveCooldown(UUID id, Cooldown cooldown) {
        write("lưu hồi chiêu", () -> {
            try (PreparedStatement ps = connection.prepareStatement(UPSERT_COOLDOWN)) {
                ps.setString(1, id.toString());
                ps.setLong(2, cooldown.lastRtpMillis());
                ps.setString(3, cooldown.world());
                ps.executeUpdate();
            }
        });
    }

    public void saveBack(UUID id, BackRecord back) {
        write("lưu vị trí quay lại", () -> {
            try (PreparedStatement ps = connection.prepareStatement(UPSERT_BACK)) {
                ps.setString(1, id.toString());
                ps.setString(2, back.world());
                ps.setDouble(3, back.x());
                ps.setDouble(4, back.y());
                ps.setDouble(5, back.z());
                ps.setFloat(6, back.yaw());
                ps.setFloat(7, back.pitch());
                ps.setLong(8, back.createdAtMillis());
                ps.executeUpdate();
            }
        });
    }

    public void deleteBack(UUID id) {
        write("xóa vị trí quay lại", () -> {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM back_locations WHERE player_uuid = ?")) {
                ps.setString(1, id.toString());
                ps.executeUpdate();
            }
        });
    }

    public void recordStat(String world, boolean success) {
        write("ghi thống kê", () -> {
            try (PreparedStatement ps = connection.prepareStatement(UPSERT_STAT)) {
                ps.setString(1, world);
                ps.setInt(2, success ? 1 : 0);
                ps.setInt(3, success ? 0 : 1);
                ps.executeUpdate();
            }
        });
    }

    private void write(String what, Sql sql) {
        writer.execute(() -> {
            try {
                sql.run();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Lỗi DB khi " + what, e);
            }
        });
    }

    private <T> T call(Callable<T> task, T fallback) {
        try {
            return writer.submit(task).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fallback;
        } catch (ExecutionException e) {
            logger.log(Level.WARNING, "Lỗi DB khi đọc dữ liệu", e.getCause());
            return fallback;
        }
    }

    @Override
    public void close() {
        writer.execute(() -> {
            try {
                if (connection != null && !connection.isClosed()) {
                    connection.close();
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Đóng data.db lỗi", e);
            }
        });
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warning("Ghi DB chưa xong sau 10 giây khi tắt plugin");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
