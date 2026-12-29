package com.speedsmp.service;

import com.speedsmp.config.Feature;
import com.speedsmp.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Toggle riêng của từng người chơi: đọc từ cache, ghi qua một luồng ghi của Database. */
public final class ToggleService {

    public static final String SCHEMA = "CREATE TABLE IF NOT EXISTS player_toggles("
            + "uuid TEXT NOT NULL, feature TEXT NOT NULL, enabled INTEGER NOT NULL, "
            + "updated_at INTEGER NOT NULL, PRIMARY KEY(uuid, feature))";

    private static final String UPSERT = "INSERT INTO player_toggles(uuid, feature, enabled, updated_at) VALUES(?, ?, ?, ?) ON CONFLICT(uuid, feature) DO UPDATE SET enabled = excluded.enabled, updated_at = excluded.updated_at";
    private static final String SELECT = "SELECT feature, enabled FROM player_toggles WHERE uuid = ?";

    private final Database database;
    private final Logger logger;
    private final Map<UUID, Map<Feature, Boolean>> cache = new ConcurrentHashMap<>();
    private volatile boolean persist = true;
    private volatile boolean defaultOn = true;
    private volatile boolean closed;

    public ToggleService(Database database, Logger logger) {
        this.database = database;
        this.logger = logger;
    }

    public void configure(boolean persist, boolean defaultOn) {
        this.persist = persist;
        this.defaultOn = defaultOn;
    }

    /** Gọi trước khi đóng Database: từ đây không gửi thêm lệnh ghi hay đọc nào. */
    public void shutdown() {
        closed = true;
    }

    /** Toggle riêng của người chơi; chưa có bản ghi thì dùng mặc định. */
    public boolean playerEnabled(UUID id, Feature feature) {
        Map<Feature, Boolean> values = cache.get(id);
        Boolean value = values == null ? null : values.get(feature);
        return value == null ? defaultOn : value;
    }

    public void set(UUID id, Feature feature, boolean enabled) {
        cache.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).put(feature, enabled);
        if (persist && !closed) {
            write(UPSERT, id.toString(), feature.key(), enabled ? 1 : 0, System.currentTimeMillis());
        }
    }

    /** Nạp toggle đã lưu khi người chơi vào server. Giá trị đã có trong cache được giữ nguyên. */
    public CompletableFuture<Void> load(UUID id) {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        return readRows(id).thenAccept(rows -> {
            Map<Feature, Boolean> values = cache.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
            rows.forEach(values::putIfAbsent);
        });
    }

    /** Giải phóng cache khi người chơi thoát. Lệnh ghi đã gửi vẫn được hoàn tất. */
    public void unload(UUID id) {
        cache.remove(id);
    }

    /** Giá trị hiệu lực của một người chơi, kể cả khi họ đang offline. */
    public CompletableFuture<Map<Feature, Boolean>> snapshot(UUID id) {
        return readRows(id).thenApply(rows -> {
            Map<Feature, Boolean> cached = cache.getOrDefault(id, Map.of());
            Map<Feature, Boolean> out = new EnumMap<>(Feature.class);
            for (Feature feature : Feature.values()) {
                Boolean value = cached.get(feature);
                if (value == null) {
                    value = rows.get(feature);
                }
                out.put(feature, value == null ? defaultOn : value);
            }
            return out;
        });
    }

    /** Lỗi ghi được ghi vào log thay vì bị nuốt; sau khi đóng server thì bỏ qua. */
    private void write(String sql, Object... values) {
        try {
            database.update(sql, values).exceptionally(error -> {
                logger.log(Level.WARNING, "Không ghi được toggle vào data.db", error);
                return null;
            });
        } catch (RejectedExecutionException error) {
            logger.log(Level.WARNING, "Bỏ qua ghi toggle vì đang đóng server", error);
        }
    }

    private CompletableFuture<Map<Feature, Boolean>> readRows(UUID id) {
        Map<Feature, Boolean> none = new EnumMap<>(Feature.class);
        if (!persist || closed) {
            return CompletableFuture.completedFuture(none);
        }
        try {
            return database.submit(connection -> {
                Map<Feature, Boolean> rows = new EnumMap<>(Feature.class);
                try (PreparedStatement statement = connection.prepareStatement(SELECT)) {
                    statement.setString(1, id.toString());
                    try (ResultSet result = statement.executeQuery()) {
                        while (result.next()) {
                            Feature feature = Feature.parse(result.getString(1));
                            if (feature != null) {
                                rows.put(feature, result.getInt(2) != 0);
                            }
                        }
                    }
                }
                return rows;
            });
        } catch (RejectedExecutionException error) {
            return CompletableFuture.completedFuture(none);
        }
    }
}
