package com.randomtp.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.randomtp.config.Messages;
import com.randomtp.gui.RtpWorldMenu;
import com.randomtp.model.Cooldown;
import com.randomtp.service.RtpService;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Cây lệnh /rtp (alias /randomtp, /wild). Quyền kiểm tra khi chạy để console vẫn dùng được lệnh quản trị. */
public final class RtpCommand {
    private static final String USE = "randomtp.use";
    private static final String BACK = "randomtp.back";
    private static final String ADMIN = "randomtp.admin";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy")
            .withZone(ZoneId.systemDefault());

    private final JavaPlugin plugin;
    private final RtpService service;
    private final Messages messages;

    private RtpCommand(JavaPlugin plugin, RtpService service, Messages messages) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
    }

    public static LiteralCommandNode<CommandSourceStack> create(JavaPlugin plugin, RtpService service,
                                                                Messages messages) {
        return new RtpCommand(plugin, service, messages).build();
    }

    private LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("rtp")
                .executes(ctx -> playerAction(ctx, USE, this::openOrRtp))
                .then(Commands.literal("gui").executes(ctx -> playerAction(ctx, USE, this::openOrRtp)))
                .then(Commands.literal("back").executes(ctx -> playerAction(ctx, BACK, service::back)))
                .then(Commands.literal("cancel").executes(ctx -> playerAction(ctx, USE, service::cancel)))
                .then(Commands.literal("other")
                        .requires(src -> src.getSender().hasPermission(ADMIN))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestPlayers)
                                .executes(ctx -> other(ctx, null))
                                .then(Commands.argument("world", StringArgumentType.word())
                                        .suggests(this::suggestWorlds)
                                        .executes(ctx -> other(ctx, StringArgumentType.getString(ctx, "world"))))))
                .then(Commands.literal("reload")
                        .requires(src -> src.getSender().hasPermission(ADMIN))
                        .executes(this::reload))
                .then(Commands.literal("info")
                        .requires(src -> src.getSender().hasPermission(ADMIN))
                        .executes(ctx -> info(ctx, null))
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(this::suggestPlayers)
                                .executes(ctx -> info(ctx, StringArgumentType.getString(ctx, "player")))))
                .then(Commands.literal("stats")
                        .requires(src -> src.getSender().hasPermission(ADMIN))
                        .executes(this::stats))
                .then(Commands.argument("world", StringArgumentType.word())
                        .suggests(this::suggestWorlds)
                        .executes(ctx -> playerAction(ctx, USE,
                                p -> service.request(p, StringArgumentType.getString(ctx, "world")))))
                .build();
    }

    private int playerAction(CommandContext<CommandSourceStack> ctx, String permission, Consumer<Player> action) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.line("player-only"));
            return 0;
        }
        if (!sender.hasPermission(permission)) {
            sender.sendMessage(messages.line("no-permission"));
            return 0;
        }
        action.accept(player);
        return Command.SINGLE_SUCCESS;
    }

    private void openOrRtp(Player player) {
        if (service.settings().gui().enabled()) {
            new RtpWorldMenu(plugin, service, messages, service.settings()).open(player);
        } else {
            service.request(player, player.getWorld().getName());
        }
    }

    private int other(CommandContext<CommandSourceStack> ctx, String world) {
        CommandSender sender = ctx.getSource().getSender();
        String name = StringArgumentType.getString(ctx, "player");
        Player target = Bukkit.getPlayerExact(name);
        if (target == null) {
            sender.sendMessage(messages.line("player-not-found", Placeholder.unparsed("player", name)));
            return 0;
        }
        service.force(sender, target, world);
        return Command.SINGLE_SUCCESS;
    }

    private int reload(CommandContext<CommandSourceStack> ctx) {
        service.reload();
        ctx.getSource().getSender().sendMessage(messages.line("rtp-reload"));
        return Command.SINGLE_SUCCESS;
    }

    private int info(CommandContext<CommandSourceStack> ctx, String name) {
        CommandSender sender = ctx.getSource().getSender();
        Player target = name != null ? Bukkit.getPlayerExact(name)
                : sender instanceof Player p ? p : null;
        if (target == null) {
            sender.sendMessage(messages.line("player-not-found", Placeholder.unparsed("player", name == null ? "-" : name)));
            return 0;
        }
        Cooldown last = service.lastRtp(target.getUniqueId());
        sender.sendMessage(messages.line("info-line",
                Placeholder.unparsed("player", target.getName()),
                Placeholder.unparsed("cooldown", service.cooldownText(target)),
                Placeholder.unparsed("world", last == null ? "-" : last.world()),
                Placeholder.unparsed("time", last == null ? "-" : TIME.format(Instant.ofEpochMilli(last.lastRtpMillis())))));
        return Command.SINGLE_SUCCESS;
    }

    private int stats(CommandContext<CommandSourceStack> ctx) {
        CommandSender sender = ctx.getSource().getSender();
        Map<String, int[]> stats = service.stats();
        if (stats.isEmpty()) {
            sender.sendMessage(messages.line("stats-empty"));
            return Command.SINGLE_SUCCESS;
        }
        sender.sendMessage(messages.line("stats-header"));
        for (Map.Entry<String, int[]> entry : stats.entrySet()) {
            sender.sendMessage(messages.line("stats-line",
                    Placeholder.unparsed("world", entry.getKey()),
                    Placeholder.unparsed("success", String.valueOf(entry.getValue()[0])),
                    Placeholder.unparsed("fail", String.valueOf(entry.getValue()[1]))));
        }
        return Command.SINGLE_SUCCESS;
    }

    private CompletableFuture<Suggestions> suggestWorlds(CommandContext<CommandSourceStack> ctx,
                                                         SuggestionsBuilder builder) {
        for (World world : Bukkit.getWorlds()) {
            builder.suggest(world.getName());
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestPlayers(CommandContext<CommandSourceStack> ctx,
                                                          SuggestionsBuilder builder) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            builder.suggest(player.getName());
        }
        return builder.buildFuture();
    }
}
