package com.speedsmp.config;

import java.util.Locale;
import java.util.logging.Logger;
import org.bukkit.configuration.file.FileConfiguration;

/** Build a new one after every reload, read all values once into a record. */
public final class ConfigReader {
    private final FileConfiguration config;
    private final Logger logger;

    public ConfigReader(FileConfiguration config, Logger logger) {
        this.config = config;
        this.logger = logger;
    }

    public int intInRange(String path, int fallback, int min, int max) {
        int value = config.getInt(path);
        if (config.isInt(path) && value >= min && value <= max) {
            return value;
        }
        return invalid(path, fallback);
    }

    public double doubleInRange(String path, double fallback, double min, double max) {
        double value = config.getDouble(path);
        if ((config.isDouble(path) || config.isInt(path)) && value >= min && value <= max) {
            return value;
        }
        return invalid(path, fallback);
    }

    public boolean boolValue(String path, boolean fallback) {
        return config.isBoolean(path) ? config.getBoolean(path) : invalid(path, fallback);
    }

    public String stringValue(String path, String fallback) {
        String value = config.getString(path);
        return value == null || value.isBlank() ? invalid(path, fallback) : value;
    }

    public <E extends Enum<E>> E enumValue(String path, E fallback) {
        String value = config.getString(path);
        if (value != null) {
            for (E constant : fallback.getDeclaringClass().getEnumConstants()) {
                if (constant.name().equals(value.toUpperCase(Locale.ROOT))) {
                    return constant;
                }
            }
        }
        return invalid(path, fallback);
    }

    private <T> T invalid(String path, T fallback) {
        logger.warning("config.yml: invalid '" + path + "', using " + fallback);
        return fallback;
    }
}
