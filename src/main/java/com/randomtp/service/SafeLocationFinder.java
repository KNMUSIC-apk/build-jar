package com.randomtp.service;

import com.randomtp.config.Settings;
import com.randomtp.config.WorldSettings;
import com.randomtp.hook.RegionHook;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Tìm điểm an toàn ngẫu nhiên. Tải chunk bất đồng bộ, còn đọc khối thì chạy trên luồng chính.
 * Hoàn thành với null nếu hết số lần thử.
 */
public final class SafeLocationFinder {
    private static final int NO_GROUND = Integer.MIN_VALUE;

    private final JavaPlugin plugin;
    private final RegionHook regions;

    private record Job(World world, WorldSettings ws, Settings.Teleport tp) {
    }

    public SafeLocationFinder(JavaPlugin plugin, RegionHook regions) {
        this.plugin = plugin;
        this.regions = regions;
    }

    public CompletableFuture<Location> find(World world, WorldSettings ws, Settings.Teleport tp) {
        return attempt(new Job(world, ws, tp), ws.attempts());
    }

    private CompletableFuture<Location> attempt(Job job, int left) {
        if (left <= 0) {
            return CompletableFuture.completedFuture(null);
        }
        double[] point = randomPoint(job.ws());
        int cx = (int) Math.floor(point[0]) >> 4;
        int cz = (int) Math.floor(point[1]) >> 4;
        return job.world().getChunkAtAsync(cx, cz, job.ws().generateChunks())
                .thenCompose(chunk -> {
                    if (chunk == null) {
                        return attempt(job, left - 1);
                    }
                    CompletableFuture<Location> checked = new CompletableFuture<>();
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        try {
                            checked.complete(inspect(job, point[0], point[1]));
                        } catch (RuntimeException e) {
                            checked.completeExceptionally(e);
                        }
                    });
                    return checked.thenCompose(found ->
                            found != null ? CompletableFuture.completedFuture(found) : attempt(job, left - 1));
                });
    }

    private static double[] randomPoint(WorldSettings ws) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double min = ws.minRadius();
        double max = ws.maxRadius();
        double dx;
        double dz;
        switch (ws.shape()) {
            case SQUARE -> {
                do {
                    dx = r.nextDouble(-max, max);
                    dz = r.nextDouble(-max, max);
                } while (Math.max(Math.abs(dx), Math.abs(dz)) < min);
            }
            case RING -> {
                double angle = r.nextDouble(Math.PI * 2);
                double radius = r.nextDouble(min, max);
                dx = Math.cos(angle) * radius;
                dz = Math.sin(angle) * radius;
            }
            default -> {
                double angle = r.nextDouble(Math.PI * 2);
                double radius = Math.sqrt(r.nextDouble(min * min, max * max));
                dx = Math.cos(angle) * radius;
                dz = Math.sin(angle) * radius;
            }
        }
        return new double[]{ws.centerX() + dx, ws.centerZ() + dz};
    }

    /** Chỉ gọi trên luồng chính. */
    private Location inspect(Job job, double x, double z) {
        World world = job.world();
        WorldSettings ws = job.ws();
        Settings.Search search = job.tp().search();
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int minY = Math.max(ws.minY(), world.getMinHeight());
        int maxY = Math.min(ws.maxY(), world.getMaxHeight() - 3);
        if (maxY < minY) {
            return null;
        }
        int groundY = findGround(world, bx, bz, minY, maxY);
        if (groundY == NO_GROUND) {
            return null;
        }
        if (!biomeAllowed(world, bx, groundY, bz, ws)) {
            return null;
        }
        if (!groundSafe(world, bx, groundY, bz, search)) {
            return null;
        }
        Location loc = new Location(world, bx + 0.5, groundY + 1, bz + 0.5,
                ThreadLocalRandom.current().nextFloat() * 360f, 0f);
        if (job.tp().respectWorldBorder() && !world.getWorldBorder().isInside(loc)) {
            return null;
        }
        if (search.avoidPlayersRadius() > 0 && !world.getNearbyPlayers(loc, search.avoidPlayersRadius()).isEmpty()) {
            return null;
        }
        if (job.tp().skipProtectedRegions() && regions != null && regions.isProtected(loc)) {
            return null;
        }
        return loc;
    }

    private static int findGround(World world, int bx, int bz, int minY, int maxY) {
        for (int y = maxY; y >= minY; y--) {
            if (!world.getBlockAt(bx, y, bz).getType().isSolid()) {
                continue;
            }
            boolean headroom = !world.getBlockAt(bx, y + 1, bz).getType().isSolid()
                    && !world.getBlockAt(bx, y + 2, bz).getType().isSolid();
            if (headroom) {
                return y;
            }
        }
        return NO_GROUND;
    }

    private static boolean biomeAllowed(World world, int bx, int y, int bz, WorldSettings ws) {
        Biome biome = world.getBiome(bx, y, bz);
        String id = biome.getKey().getKey().toUpperCase(Locale.ROOT);
        if (ws.blockedBiomes().contains(id)) {
            return false;
        }
        return ws.allowedBiomes().isEmpty() || ws.allowedBiomes().contains(id);
    }

    private static boolean groundSafe(World world, int bx, int groundY, int bz, Settings.Search search) {
        int pad = search.radiusPadding();
        for (int dx = -pad; dx <= pad; dx++) {
            for (int dz = -pad; dz <= pad; dz++) {
                Material below = world.getBlockAt(bx + dx, groundY, bz + dz).getType();
                if (!below.isSolid() || search.unsafeBelow().contains(below)) {
                    return false;
                }
            }
        }
        Block feet = world.getBlockAt(bx, groundY + 1, bz);
        Block head = world.getBlockAt(bx, groundY + 2, bz);
        return !search.unsafeBlocks().contains(feet.getType()) && !search.unsafeBlocks().contains(head.getType());
    }
}
