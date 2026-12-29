package com.speedsmp.service;

import com.speedsmp.config.Messages;
import com.speedsmp.config.Settings;
import com.speedsmp.util.Blocks;
import com.speedsmp.util.Flood;
import com.speedsmp.util.Notify;
import com.speedsmp.util.Spread;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Đào cả mạch quặng cùng loại trong bán kính hộp quanh khối đầu tiên, chia nhỏ qua nhiều tick. */
public final class VeinMiner {

    private static final int ORES_PER_TICK = 8;

    private final JavaPlugin plugin;
    private final Supplier<Settings> settings;
    private final ChainBreaker chain;
    private final OreDoubling doubling;
    private final Messages messages;

    public VeinMiner(JavaPlugin plugin, Supplier<Settings> settings, ChainBreaker chain, OreDoubling doubling, Messages messages) {
        this.plugin = plugin;
        this.settings = settings;
        this.chain = chain;
        this.doubling = doubling;
        this.messages = messages;
    }

    /** Gọi khi khối quặng đầu tiên đang được phá. Khối đó vẫn do server phá. */
    public void mine(Player player, Block origin) {
        Settings s = settings.get();
        World world = origin.getWorld();
        Material type = origin.getType();
        int radius = s.veinRadius();
        List<int[]> vein = Flood.collect(origin.getX(), origin.getY(), origin.getZ(), radius, radius,
                s.veinMaxBlocks(), (x, y, z) -> world.getBlockAt(x, y, z).getType() == type);
        Predicate<Material> tool = s.veinRequirePickaxe() ? Blocks::isPickaxe : material -> true;
        boolean respect = s.veinRespectProtection();
        AtomicBoolean protectedHit = new AtomicBoolean();
        List<BooleanSupplier> work = new ArrayList<>(vein.size());
        for (int[] cell : vein) {
            if (cell[0] == origin.getX() && cell[1] == origin.getY() && cell[2] == origin.getZ()) {
                continue;
            }
            work.add(() -> breakOre(player, world, cell, type, tool, respect, protectedHit));
        }
        Spread.run(plugin, work, ORES_PER_TICK, () -> {
            if (protectedHit.get()) {
                Notify.send(messages, player, "veinminer-blocked-protected");
            }
            if (vein.size() >= s.veinMaxBlocks()) {
                Notify.send(messages, player, "veinminer-limit", "max", String.valueOf(s.veinMaxBlocks()));
            }
        });
    }

    /** Đào một khối trong mạch. Trả về false để dừng cả danh sách. */
    private boolean breakOre(Player player, World world, int[] cell, Material type, Predicate<Material> tool,
                             boolean respect, AtomicBoolean protectedHit) {
        if (!player.isOnline()) {
            return false;
        }
        Block block = world.getBlockAt(cell[0], cell[1], cell[2]);
        if (block.getType() != type) {
            return true;
        }
        boolean doubled = doubling.roll(player, block, player.getInventory().getItemInMainHand(), true);
        ChainBreaker.Step step = chain.step(player, block, tool, doubled, respect);
        if (step == ChainBreaker.Step.PROTECTED) {
            protectedHit.set(true);
            return true;
        }
        return step == ChainBreaker.Step.DONE;
    }
}
