package com.speedsmp.storage;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** SQLite on one thread: work runs in the order submitted, so a load after a save sees the save. */
public final class Database implements AutoCloseable {
    @FunctionalInterface
    public interface Query<T> {
        T run(Connection connection) throws SQLException;
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Connection connection;
    private final Logger logger;

    public Database(File file, Logger logger, String... schema) throws SQLException {
        this.logger = logger;
        File folder = file.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new SQLException("Cannot create " + folder);
        }
        try {
            // Driver SQLite đã được shade kèm trong JAR; gọi Class.forName để chắc chắn
            // nó được đăng ký với DriverManager ngay cả khi classloader của plugin
            // chưa nhìn thấy nó qua ServiceLoader.
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {
            // Thiếu driver: getConnection bên dưới sẽ ném SQLException rõ ràng.
        }
        connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            for (String sql : schema) {
                statement.execute(sql);
            }
        }
    }

    public <T> CompletableFuture<T> submit(Query<T> query) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return query.run(connection);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, io);
    }

    /** Use ? for every value. The future holds the number of changed rows. */
    public CompletableFuture<Integer> update(String sql, Object... values) {
        return submit(db -> {
            try (PreparedStatement statement = db.prepareStatement(sql)) {
                for (int i = 0; i < values.length; i++) {
                    statement.setObject(i + 1, values[i]);
                }
                return statement.executeUpdate();
            }
        });
    }

    /** All statements succeed or none do. */
    public <T> CompletableFuture<T> transaction(Query<T> query) {
        return submit(db -> {
            db.setAutoCommit(false);
            try {
                T result = query.run(db);
                db.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                db.rollback();
                throw e;
            } finally {
                db.setAutoCommit(true);
            }
        });
    }

    /** Waits for queued writes. */
    @Override
    public void close() {
        io.shutdown();
        try {
            if (!io.awaitTermination(15, TimeUnit.SECONDS)) {
                logger.severe("Database writes did not finish in time");
                io.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            connection.close();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Cannot close database", e);
        }
    }
}
