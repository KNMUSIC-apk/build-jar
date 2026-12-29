package com.speedsmp.listener;

import com.speedsmp.config.Feature;
import com.speedsmp.config.Settings;
import com.speedsmp.service.ContainerOwners;
import com.speedsmp.service.Features;
import java.util.function.Supplier;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BrewingStartEvent;

/** Pha thuốc nhanh: đặt thời gian một chu kỳ pha bằng ticks-per-brew (mặc định 10 tick = 0,5 giây). */
public final class BrewListener implements Listener {

    private final Supplier<Settings> settings;
    private final Features features;
    private final ContainerOwners owners;

    public BrewListener(Supplier<Settings> settings, Features features, ContainerOwners owners) {
        this.settings = settings;
        this.features = features;
        this.owners = owners;
    }

    @EventHandler
    public void onBrew(BrewingStartEvent event) {
        Block block = event.getBlock();
        if (!features.blockOn(owners.ownerOf(block), Feature.BREW)) {
            return;
        }
        event.setTotalBrewTime(settings.get().brewTicks());
    }
}
