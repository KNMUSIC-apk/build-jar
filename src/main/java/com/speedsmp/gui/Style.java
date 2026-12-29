package com.speedsmp.gui;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;

public final class Style {
    private static final String SMALL_CAPS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";
    private static final int CHAT_CENTER = 160;

    private Style() {}

    /** Apply to untrusted text before putting it in a MiniMessage string. */
    public static String escape(String text) {
        return MiniMessage.miniMessage().escapeTags(text);
    }

    /** English/ASCII labels only: text with accents is returned unchanged so it never looks mixed. */
    public static String smallCaps(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c > 127) {
                return text;
            }
            char lower = Character.toLowerCase(c);
            out.append(lower >= 'a' && lower <= 'z' ? SMALL_CAPS.charAt(lower - 'a') : c);
        }
        return out.toString();
    }

    public static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            if (!line.isEmpty() && line.length() + 1 + word.length() > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (!line.isEmpty()) {
                line.append(' ');
            }
            line.append(word);
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    public static String bar(long value, long max, int length) {
        int filled = max <= 0 ? 0 : (int) Math.clamp(Math.round((double) value / max * length), 0L, (long) length);
        return "<" + Theme.SUCCESS + ">" + "▮".repeat(filled) + "<#444444>" + "▮".repeat(length - filled);
    }

    /** Approximate centering for the default font and chat width. */
    public static Component center(Component line) {
        int spaces = Math.max(0, CHAT_CENTER - width(line, false) / 2) / 4;
        return Component.text(" ".repeat(spaces)).append(line);
    }

    private static int width(Component component, boolean inheritedBold) {
        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        boolean bold = state == TextDecoration.State.NOT_SET ? inheritedBold : state == TextDecoration.State.TRUE;
        int total = 0;
        if (component instanceof TextComponent text) {
            for (char c : Normalizer.normalize(text.content(), Normalizer.Form.NFD).toCharArray()) {
                if (Character.getType(c) != Character.NON_SPACING_MARK) {
                    total += charWidth(c) + (bold ? 1 : 0);
                }
            }
        }
        for (Component child : component.children()) {
            total += width(child, bold);
        }
        return total;
    }

    private static int charWidth(char c) {
        if ("i!.,:;'|".indexOf(c) >= 0) {
            return 2;
        }
        if (c == 'l' || c == '`') {
            return 3;
        }
        if ("It[](){}\" *".indexOf(c) >= 0) {
            return 4;
        }
        if ("fk<>".indexOf(c) >= 0) {
            return 5;
        }
        return c < 128 || c == 'đ' || c == 'Đ' ? 6 : 8;
    }
}
