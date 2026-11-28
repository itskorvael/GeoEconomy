package io.github.itskorvael.geoeconomy.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every message key written in the code must exist in messages.yml, or the player would see the raw key. */
class MessageKeysTest {

    private static final Pattern KEY = Pattern.compile("\"([a-z][a-z-]*(?:\\.[a-z0-9][a-z0-9-]*[a-z0-9])+)\"");

    @Test
    void everyKeyUsedInTheCodeIsDefined() throws IOException {
        YamlConfiguration messages = new YamlConfiguration();
        try {
            messages.loadFromString(Files.readString(Path.of("src/main/resources/messages.yml")));
        } catch (org.bukkit.configuration.InvalidConfigurationException e) {
            throw new IOException(e);
        }
        Set<String> sections = messages.getKeys(false);
        Set<String> missing = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java") && !p.getFileName().toString().equals("Settings.java")).toList()) {
                // (Settings reads config.yml keys, not message keys)
                Matcher m = KEY.matcher(Files.readString(file));
                while (m.find()) {
                    String key = m.group(1);
                    String first = key.substring(0, key.indexOf('.'));
                    if (sections.contains(first) && !messages.contains(key)) {
                        missing.add(file.getFileName() + ": " + key);
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), "Message keys missing from messages.yml: " + missing);
    }
}
