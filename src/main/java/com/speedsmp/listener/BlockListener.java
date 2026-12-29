package com.speedsmp.listener;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.service.ChainBreaker;
import com.speedsmp.service.ContainerOwners;
import com.speedsmp.service.Features;
import com.speedsmp.service.OreDoubling;
import com.speedsmp.service.PlacedLogs;
import com.speedsmp.service.TreeFeller;
import com.speedsmp.service.VeinMiner;
import com.speedsmp.util.Blocks;
import java.util.List;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.ItemStack;

/** Điều phối khi người chơi phá khối: chặt cây, đào mạch, nhân đôi quặng và theo dõi gỗ đặt tay. */
public final class BlockListener implements Listener {

    private final Supplier<Settings> settings;
    private final Features features;
    private final ChainBreaker chain;
    private final PlacedLogs placed;
    private final ContainerOwners owners;
    private final OreDoubling doubling;
    private final TreeFeller treeFeller;
    private final VeinMiner veinMiner;

    public BlockListener(Supplier<Settings> settings, Features features, ChainBreaker chain, PlacedLogs placed,
                         ContainerOwners owners, OreDoubling doubling, TreeFeller treeFeller, VeinMiner veinMiner) {
        this.settings = settings;
        this.features = features;
        this.chain = chain;
        this.placed = placed;
        this.owners = owners;
        this.doubling = doubling;
        this.treeFeller = treeFeller;
        this.veinMiner = veinMiner;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (chain.isRunning()) {
            return;
        }
        Block block = event.getBlock();
        Player player = event.getPlayer();
        Material type = block.getType();
        if (ContainerOwners.isContainer(type)) {
            owners.forget(block);
        }
        boolean playerLog = Blocks.isLog(type) && placed.contains(block);
        if (Blocks.isLog(type)) {
            placed.forget(block);
        }
        Settings s = settings.get();
        ItemStack hand = player.getInventory().getItemInMainHand();

        // Khi bật theo dõi gỗ đặt tay mà chưa nạp xong danh sách, không chặt cây nào.
        boolean trackingBlocked = s.treeTrackPlaced() && (playerLog || !placed.ready());
        if (Blocks.isLog(type) && !trackingBlocked
                && features.canUse(player, Feature.TREEFELL)
                && (!s.treeRequireAxe() || Blocks.isAxe(hand.getType()))
                && activated(player, s.treeActivation())) {
            treeFeller.fell(player, block);
        }
        if (Blocks.isOre(type)) {
            if (features.canUse(player, Feature.VEINMINER)
                    && (!s.veinRequirePickaxe() || Blocks.isPickaxe(hand.getType()))) {
                veinMiner.mine(player, block);
            }
            if (event.isDropItems()) {
                doubling.applyToOrigin(player, block, hand);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (Blocks.isLog(block.getType()) && settings.get().treeTrackPlaced()) {
            placed.add(block);
        }
    }

    /** Gỗ bị nổ phá không còn là gỗ đặt tay; xóa khỏi danh sách để không sót dữ liệu. */
    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        forgetLogs(event.blockList());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        forgetLogs(event.blockList());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        placed.forget(event.getBlock());
    }

    private void forgetLogs(List<Block> blocks) {
        for (Block block : blocks) {
            if (Blocks.isLog(block.getType())) {
                placed.forget(block);
            }
        }
    }

    private static boolean activated(Player player, Settings.Activation activation) {
        return switch (activation) {
            case ALWAYS -> true;
            case SNEAK -> player.isSneaking();
            case STAND -> !player.isSneaking();
        };
    }
}
