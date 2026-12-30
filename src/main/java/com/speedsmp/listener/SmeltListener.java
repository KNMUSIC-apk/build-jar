package com.speedsmp.listener;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.service.ContainerOwners;
import com.speedsmp.service.Features;
import java.util.function.Supplier;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.FurnaceStartSmeltEvent;

/** Nung nhanh: đặt thời gian nấu một vật phẩm bằng 20 tick. Nhiên liệu vẫn cháy theo vanilla. */
public final class SmeltListener implements Listener {

    private final Supplier<Settings> settings;
    private final Features features;
    private final ContainerOwners owners;

    public SmeltListener(Supplier<Settings> settings, Features features, ContainerOwners owners) {
        this.settings = settings;
        this.features = features;
        this.owners = owners;
    }

    @EventHandler
    public void onSmelt(FurnaceStartSmeltEvent event) {
        Settings s = settings.get();
        Block block = event.getBlock();
        if (!s.smeltApply().contains(block.getType())) {
            return;
        }
        if (!features.blockOn(owners.ownerOf(block), Feature.SMELT)) {
            return;
        }
        event.setTotalCookTime(s.smeltCookTicks());
    }
}
