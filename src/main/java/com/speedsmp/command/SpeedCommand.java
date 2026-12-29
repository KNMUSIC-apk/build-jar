package com.speedsmp.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.speedsmp.SpeedSMP;
import com.speedsmp.config.Feature;
import com.speedsmp.config.Messages;
import com.speedsmp.gui.ToggleMenu;
import com.speedsmp.util.Notify;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /speedsmp và các lệnh con. Lệnh chỉ kiểm tra đầu vào rồi gọi service. */
public final class SpeedCommand {

    private static final SuggestionProvider<CommandSourceStack> FEATURES = (context, builder) -> {
        for (Feature feature : Feature.values()) {
            builder.suggest(feature.key());
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> STATES = (context, builder) -> {
        builder.suggest("on");
        builder.suggest("off");
        return builder.buildFuture();
    };

    private SpeedCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> create(SpeedSMP plugin) {
        return Commands.literal("speedsmp")
                .requires(source -> source.getSender().hasPermission("speedsmp.use"))
                .executes(ctx -> status(plugin, ctx.getSource().getSender()))
                .then(Commands.literal("toggle")
                        .requires(source -> source.getSender().hasPermission("speedsmp.toggle"))
                        .then(Commands.argument("feature", StringArgumentType.word())
                                .suggests(FEATURES)
                                .executes(ctx -> toggleSelf(plugin, ctx.getSource().getSender(),
                                        ctx.getArgument("feature", String.class)))))
                .then(Commands.literal("toggles")
                        .requires(source -> source.getSender().hasPermission("speedsmp.use"))
                        .executes(ctx -> openMenu(plugin, ctx.getSource().getSender())))
                .then(Commands.literal("admin")
                        .requires(source -> source.getSender().hasPermission("speedsmp.admin"))
                        .then(Commands.literal("toggle")
                                .then(Commands.argument("feature", StringArgumentType.word())
                                        .suggests(FEATURES)
                                        .then(Commands.argument("state", StringArgumentType.word())
                                                .suggests(STATES)
                                                .executes(ctx -> adminToggle(plugin, ctx.getSource().getSender(),
                                                        ctx.getArgument("feature", String.class),
                                                        ctx.getArgument("state", String.class)))))))
                .then(Commands.literal("reload")
                        .requires(source -> source.getSender().hasPermission("speedsmp.admin"))
                        .executes(ctx -> {
                            plugin.reloadAll();
                            Notify.send(plugin.messages(), ctx.getSource().getSender(), "reload-success");
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("info")
                        .requires(source -> source.getSender().hasPermission("speedsmp.admin"))
                        .executes(ctx -> status(plugin, ctx.getSource().getSender()))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(ctx -> info(plugin, ctx.getSource().getSender(),
                                        ctx.getArgument("player", String.class)))))
                .build();
    }

    private static int status(SpeedSMP plugin, CommandSender sender) {
        Messages messages = plugin.messages();
        if (sender instanceof Player player) {
            Map<Feature, Boolean> own = new EnumMap<>(Feature.class);
            for (Feature feature : Feature.values()) {
                own.put(feature, plugin.toggles().playerEnabled(player.getUniqueId(), feature));
            }
            Notify.send(messages, sender, "info-player", placeholders(plugin, player.getName(), own));
        }
        Map<Feature, Boolean> global = new EnumMap<>(Feature.class);
        for (Feature feature : Feature.values()) {
            global.put(feature, plugin.features().globalOn(feature));
        }
        Notify.send(messages, sender, "info-global", placeholders(plugin, "", global));
        return Command.SINGLE_SUCCESS;
    }

    private static int toggleSelf(SpeedSMP plugin, CommandSender sender, String raw) {
        Messages messages = plugin.messages();
        if (!(sender instanceof Player player)) {
            Notify.send(messages, sender, "players-only");
            return 0;
        }
        Feature feature = Feature.parse(raw);
        if (feature == null) {
            Notify.send(messages, sender, "toggle-unknown");
            return 0;
        }
        if (feature.permission() != null && !player.hasPermission(feature.permission())) {
            Notify.send(messages, sender, "no-permission");
            return 0;
        }
        UUID id = player.getUniqueId();
        boolean next = !plugin.toggles().playerEnabled(id, feature);
        plugin.toggles().set(id, feature, next);
        Notify.send(messages, sender, "toggle-success",
                "state", Notify.word(messages, next ? "word-on" : "word-off"),
                "feature", feature.label());
        if (!plugin.features().globalOn(feature)) {
            Notify.send(messages, sender, "toggle-server-off", "feature", feature.label());
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int openMenu(SpeedSMP plugin, CommandSender sender) {
        if (!(sender instanceof Player player)) {
            Notify.send(plugin.messages(), sender, "players-only");
            return 0;
        }
        new ToggleMenu(plugin, plugin.messages(), plugin.features(), plugin.toggles()).open(player);
        return Command.SINGLE_SUCCESS;
    }

    private static int adminToggle(SpeedSMP plugin, CommandSender sender, String raw, String stateRaw) {
        Messages messages = plugin.messages();
        Feature feature = Feature.parse(raw);
        if (feature == null) {
            Notify.send(messages, sender, "toggle-unknown");
            return 0;
        }
        Boolean on = parseState(stateRaw);
        if (on == null) {
            Notify.send(messages, sender, "admin-toggle-invalid");
            return 0;
        }
        plugin.setGlobal(feature, on);
        Notify.send(messages, sender, "admin-toggle-success",
                "feature", feature.label(),
                "state", Notify.word(messages, on ? "word-on" : "word-off"));
        return Command.SINGLE_SUCCESS;
    }

    private static int info(SpeedSMP plugin, CommandSender sender, String name) {
        Messages messages = plugin.messages();
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
        if (target == null) {
            Notify.send(messages, sender, "player-not-found", "player", name);
            return 0;
        }
        plugin.toggles().snapshot(target.getUniqueId()).thenAccept(values ->
                Bukkit.getScheduler().runTask(plugin, () ->
                        Notify.send(messages, sender, "info-player", placeholders(plugin, name, values))));
        return Command.SINGLE_SUCCESS;
    }

    /** Cặp tên/giá trị cho placeholder: player, rồi từng tính năng bật/tắt. */
    private static String[] placeholders(SpeedSMP plugin, String player, Map<Feature, Boolean> values) {
        List<String> out = new ArrayList<>(List.of("player", player));
        for (Feature feature : Feature.values()) {
            out.add(feature.key());
            out.add(Notify.word(plugin.messages(), values.get(feature) ? "word-on" : "word-off"));
        }
        return out.toArray(String[]::new);
    }

    private static Boolean parseState(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "on", "true" -> true;
            case "off", "false" -> false;
            default -> null;
        };
    }
}
