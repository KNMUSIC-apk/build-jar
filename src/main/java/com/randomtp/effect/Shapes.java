package com.randomtp.effect;

import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.util.Vector;

public final class Shapes {
    private Shapes() {}

    public static void circle(Location center, double radius, int points, Consumer<Location> draw) {
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            draw.accept(center.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
    }

    /** Both locations in the same world. */
    public static void line(Location from, Location to, double step, Consumer<Location> draw) {
        Vector delta = to.toVector().subtract(from.toVector());
        int n = Math.max(1, (int) Math.ceil(delta.length() / step));
        for (int i = 0; i <= n; i++) {
            draw.accept(from.clone().add(delta.clone().multiply((double) i / n)));
        }
    }

    public static void sphere(Location center, double radius, int points, Consumer<Location> draw) {
        for (int i = 0; i < points; i++) {
            double y = 1 - 2.0 * (i + 0.5) / points;
            double ring = Math.sqrt(1 - y * y);
            double a = i * 2.399963;
            draw.accept(center.clone().add(Math.cos(a) * ring * radius, y * radius, Math.sin(a) * ring * radius));
        }
    }

    public static Location helix(Location base, double radius, int tick) {
        double a = tick * 0.4;
        return base.clone().add(Math.cos(a) * radius, tick * 0.08, Math.sin(a) * radius);
    }
}
