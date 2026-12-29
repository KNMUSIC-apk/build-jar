package com.speedsmp.service;

import com.speedsmp.config.Messages;
import com.speedsmp.config.Settings;
import com.speedsmp.util.Blocks;
import com.speedsmp.util.Flood;
import com.speedsmp.util.Notify;
import com.speedsmp.util.Spread;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Chặt cả cây khi phá một khối gỗ: chỉ cây có lá tự nhiên, nằm trên đất, không chặt gỗ người chơi đặt.
 * Việc chặt và rụng lá được chia nhỏ qua nhiều tick để không gây giật server.
 */
public final class TreeFeller {

    private static final int REACH_XZ = 10;
    private static final int REACH_Y = 32;
    private static final int LEAF_CHECK = 2;
    private static final int DECAY_REACH = 3;
    private static final int DECAY_LIMIT = 2000;
    private static final int LOGS_PER_TICK = 8;
    private static final int LEAVES_PER_TICK = 100;

    private final JavaPlugin plugin;
    private final Supplier<Settings> settings;
    private final ChainBreaker chain;
    private final PlacedLogs placed;
    private final Messages messages;

    public TreeFeller(JavaPlugin plugin, Supplier<Settings> settings, ChainBreaker chain, PlacedLogs placed, Messages messages) {
        this.plugin = plugin;
        this.settings = settings;
        this.chain = chain;
        this.placed = placed;
        this.messages = messages;
    }

    /** Gọi khi khối gỗ đầu tiên đang được phá. Khối đó vẫn do server phá. */
    public void fell(Player player, Block origin) {
        Settings s = settings.get();
        World world = origin.getWorld();
        Material wood = origin.getType();
        List<int[]> cluster = Flood.collect(origin.getX(), origin.getY(), origin.getZ(), REACH_XZ, REACH_Y,
                s.treeMaxBlocks(), (x, y, z) -> {
                    Block block = world.getBlockAt(x, y, z);
                    return block.getType() == wood && !(s.treeTrackPlaced() && placed.contains(block));
                });
        if (s.treeNaturalLeaves() && !hasNaturalLeaves(world, cluster)) {
            return;
        }
        int[] base = cluster.stream().min(Comparator.comparingInt((int[] c) -> c[1])).orElseThrow();
        if (s.treeRequireGround() && !Blocks.isGround(world.getBlockAt(base[0], base[1] - 1, base[2]).getType())) {
            return;
        }
        Predicate<Material> tool = s.treeRequireAxe() ? Blocks::isAxe : type -> true;
        cluster.sort(Comparator.comparingInt((int[] c) -> c[1]).reversed());
        boolean respect = s.treeRespectProtection();
        AtomicBoolean protectedHit = new AtomicBoolean();
        List<BooleanSupplier> work = new ArrayList<>(cluster.size());
        for (int[] cell : cluster) {
            if (cell[0] == origin.getX() && cell[1] == origin.getY() && cell[2] == origin.getZ()) {
                continue;
            }
            work.add(() -> cutLog(player, world, cell, wood, tool, respect, protectedHit));
        }
        Material sapling = Blocks.saplingFor(wood);
        boolean replant = s.treeReplant() && sapling != null;
        boolean decay = s.treeFastLeaf();
        Spread.run(plugin, work, LOGS_PER_TICK, () -> {
            if (protectedHit.get()) {
                Notify.send(messages, player, "treefell-blocked-protected");
            }
            if (cluster.size() >= s.treeMaxBlocks()) {
                Notify.send(messages, player, "treefell-limit", "max", String.valueOf(s.treeMaxBlocks()));
            }
            if (replant) {
                replant(world, base, sapling);
            }
            if (decay) {
                decayLeaves(player, world, cluster, respect);
            }
        });
    }

    /** Phá một khối gỗ của cây. Trả về false để dừng cả danh sách. */
    private boolean cutLog(Player player, World world, int[] cell, Material wood, Predicate<Material> tool,
                           boolean respect, AtomicBoolean protectedHit) {
        if (!player.isOnline()) {
            return false;
        }
        Block block = world.getBlockAt(cell[0], cell[1], cell[2]);
        if (block.getType() != wood) {
            return true;
        }
        ChainBreaker.Step step = chain.step(player, block, tool, false, respect);
        if (step == ChainBreaker.Step.PROTECTED) {
            protectedHit.set(true);
            return true;
        }
        return step == ChainBreaker.Step.DONE;
    }

    /** Trồng lại cây con tại vị trí gốc. */
    private static void replant(World world, int[] base, Material sapling) {
        Block spot = world.getBlockAt(base[0], base[1], base[2]);
        Block ground = world.getBlockAt(base[0], base[1] - 1, base[2]);
        if (spot.getType().isAir() && Blocks.isGround(ground.getType())) {
            spot.setType(sapling);
        }
    }

    /** Lá tự nhiên quanh cây làm rụng nhanh; lá nằm trong claim bị chặn thì giữ nguyên. */
    private void decayLeaves(Player player, World world, List<int[]> logs, boolean respect) {
        Set<Block> leaves = new HashSet<>();
        for (int[] log : logs) {
            for (int dx = -DECAY_REACH; dx <= DECAY_REACH; dx++) {
                for (int dy = -DECAY_REACH; dy <= DECAY_REACH; dy++) {
                    for (int dz = -DECAY_REACH; dz <= DECAY_REACH; dz++) {
                        Block block = world.getBlockAt(log[0] + dx, log[1] + dy, log[2] + dz);
                        if (leaves.size() < DECAY_LIMIT && Blocks.isNaturalLeaves(block)) {
                            leaves.add(block);
                        }
                    }
                }
            }
        }
        List<BooleanSupplier> work = new ArrayList<>(leaves.size());
        for (Block leaf : leaves) {
            work.add(() -> {
                if (!player.isOnline()) {
                    return false;
                }
                if (Blocks.isNaturalLeaves(leaf) && chain.permitted(player, leaf, respect)) {
                    leaf.breakNaturally();
                }
                return true;
            });
        }
        Spread.run(plugin, work, LEAVES_PER_TICK, () -> { });
    }

    private boolean hasNaturalLeaves(World world, List<int[]> logs) {
        for (int[] log : logs) {
            for (int dx = -LEAF_CHECK; dx <= LEAF_CHECK; dx++) {
                for (int dy = -LEAF_CHECK; dy <= LEAF_CHECK; dy++) {
                    for (int dz = -LEAF_CHECK; dz <= LEAF_CHECK; dz++) {
                        if (Blocks.isNaturalLeaves(world.getBlockAt(log[0] + dx, log[1] + dy, log[2] + dz))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
