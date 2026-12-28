package com.randomtp.hook;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Kiểm tra vùng được bảo vệ của WorldGuard và GriefPrevention qua reflection.
 * Lỗi khi gọi API được ghi log một lần và coi như không bảo vệ, để RTP không bị kẹt.
 */
public final class RegionHook {
    private final JavaPlugin plugin;
    private final boolean griefPrevention;
    private final boolean worldGuard;
    private boolean warned;

    private RegionHook(JavaPlugin plugin, boolean griefPrevention, boolean worldGuard) {
        this.plugin = plugin;
        this.griefPrevention = griefPrevention;
        this.worldGuard = worldGuard;
    }

    /** Trả về null nếu không có plugin bảo vệ nào. */
    public static RegionHook detect(JavaPlugin plugin) {
        boolean gp = isEnabled(plugin, "GriefPrevention");
        boolean wg = isEnabled(plugin, "WorldGuard");
        if (!gp && !wg) {
            plugin.getLogger().info("Không có WorldGuard/GriefPrevention, bỏ qua kiểm tra vùng bảo vệ.");
            return null;
        }
        return new RegionHook(plugin, gp, wg);
    }

    private static boolean isEnabled(Plugin plugin, String name) {
        Plugin other = plugin.getServer().getPluginManager().getPlugin(name);
        return other != null && other.isEnabled();
    }

    public boolean isProtected(Location location) {
        try {
            if (griefPrevention && griefPreventionClaim(location)) {
                return true;
            }
            return worldGuard && worldGuardRegion(location);
        } catch (ReflectiveOperationException | RuntimeException e) {
            if (!warned) {
                warned = true;
                plugin.getLogger().log(Level.WARNING,
                        "Không kiểm tra được vùng bảo vệ (API không khớp?), bỏ qua kiểm tra này", e);
            }
            return false;
        }
    }

    private static boolean griefPreventionClaim(Location location) throws ReflectiveOperationException {
        Class<?> gp = Class.forName("me.ryanhamshire.GriefPrevention.GriefPrevention");
        Object instance = gp.getField("instance").get(null);
        Object store = gp.getField("dataStore").get(instance);
        Class<?> dataStore = Class.forName("me.ryanhamshire.GriefPrevention.DataStore");
        Class<?> claim = Class.forName("me.ryanhamshire.GriefPrevention.Claim");
        Method getClaimAt = dataStore.getMethod("getClaimAt", Location.class, boolean.class, claim);
        return getClaimAt.invoke(store, location, true, null) != null;
    }

    private static boolean worldGuardRegion(Location location) throws ReflectiveOperationException {
        Class<?> wgClass = Class.forName("com.sk89q.worldguard.WorldGuard");
        Object wg = wgClass.getMethod("getInstance").invoke(null);
        Class<?> platform = Class.forName("com.sk89q.worldguard.internal.platform.WorldGuardPlatform");
        Object container = platform.getMethod("getRegionContainer").invoke(wgClass.getMethod("getPlatform").invoke(wg));
        Class<?> containerClass = Class.forName("com.sk89q.worldguard.protection.regions.RegionContainer");
        Object query = containerClass.getMethod("createQuery").invoke(container);
        Class<?> adapter = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter");
        Object weLocation = adapter.getMethod("adapt", Location.class).invoke(null, location);
        Class<?> weLocationClass = Class.forName("com.sk89q.worldedit.util.Location");
        Class<?> queryClass = Class.forName("com.sk89q.worldguard.protection.regions.RegionQuery");
        Object regions = queryClass.getMethod("getApplicableRegions", weLocationClass).invoke(query, weLocation);
        Class<?> regionSet = Class.forName("com.sk89q.worldguard.protection.ApplicableRegionSet");
        Collection<?> list = (Collection<?>) regionSet.getMethod("getRegions").invoke(regions);
        return !list.isEmpty();
    }
}
