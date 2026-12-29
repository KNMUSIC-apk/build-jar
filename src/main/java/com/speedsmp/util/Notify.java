package com.speedsmp.util;

import com.speedsmp.config.Messages;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;

/** Gửi tin nhắn kèm tiền tố từ messages.yml. */
public final class Notify {

    private Notify() {
    }

    public static void send(Messages messages, CommandSender to, String key, String... placeholders) {
        to.sendMessage(messages.get("prefix").append(messages.get(key, placeholders)));
    }

    /** Chữ thuần của một tin nhắn, dùng làm giá trị placeholder như bật/tắt. */
    public static String word(Messages messages, String key) {
        return PlainTextComponentSerializer.plainText().serialize(messages.get(key));
    }
}
