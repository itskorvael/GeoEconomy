package io.github.itskorvael.geoeconomy.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;

/**
 * MiniMessage templates from {@code messages.yml}. Keys are dotted paths
 * ({@code bounty.placed}); a missing key renders as the key itself so a typo
 * is obvious rather than silent.
 */
public final class Messages {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final FileConfiguration file;

    public Messages(FileConfiguration file) {
        this.file = file;
    }

    /** Minor units written out as 12.34 (no currency symbol). */
    public static String minorText(long minor) {
        return io.github.itskorvael.geoeconomy.ledger.Money.plain(minor);
    }

    /** A plain-text placeholder (never parsed as MiniMessage). */
    public static TagResolver p(String name, Object value) {
        return Placeholder.unparsed(name, String.valueOf(value));
    }

    /** A placeholder that is itself a component (e.g. a coloured flag list). */
    public static TagResolver c(String name, Component value) {
        return Placeholder.component(name, value);
    }

    public Component get(String key, TagResolver... resolvers) {
        String template = file.getString(key);
        if (template == null) {
            return Component.text(key);
        }
        return MM.deserialize(template, resolvers);
    }

    /** A list of lines (item lore), each rendered separately. */
    public List<Component> getList(String key, TagResolver... resolvers) {
        List<String> raw = file.getStringList(key);
        if (raw.isEmpty()) {
            return List.of(Component.text(key));
        }
        return raw.stream().map(line -> MM.deserialize(line, resolvers)).toList();
    }

    /** The message with the plugin prefix in front. */
    public Component prefixed(String key, TagResolver... resolvers) {
        return get("prefix").append(get(key, resolvers));
    }

    public void send(CommandSender to, String key, TagResolver... resolvers) {
        to.sendMessage(prefixed(key, resolvers));
    }

    /** Sends without the prefix (list rows, continuation lines). */
    public void sendRaw(CommandSender to, String key, TagResolver... resolvers) {
        to.sendMessage(get(key, resolvers));
    }
}
