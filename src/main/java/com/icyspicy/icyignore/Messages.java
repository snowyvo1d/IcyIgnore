package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;

public final class Messages {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final Plugin plugin;
    private FileConfiguration config;

    public Messages(Plugin plugin) {
        this.plugin = plugin;
        this.config = plugin.getConfig();
    }

    /** Vuelve a leer el config.yml (para /icy reload). */
    public void reload() {
        plugin.reloadConfig();
        config = plugin.getConfig();
    }

    /** Acceso directo al config (para números, listas y opciones). */
    public FileConfiguration config() {
        return config;
    }

    /**
     * Mensaje del config con sus variables. Ejemplo:
     * get("ignore.blocked", "player", "Alex", "time", "30 min")
     * Si falta en tu config.yml, usa el que viene de fábrica en el plugin.
     */
    public Component get(String key, String... vars) {
        String text = config.getString("messages." + key);
        if (text == null) {
            text = "<red>Falta el mensaje: " + key;
        }
        TagResolver.Builder resolvers = TagResolver.builder();
        for (int i = 0; i + 1 < vars.length; i += 2) {
            resolvers.resolver(Placeholder.unparsed(vars[i], vars[i + 1]));
        }
        return MINI.deserialize(text, resolvers.build());
    }

    /** Texto simple de la sección "help" (sin formato). */
    public String raw(String key) {
        String text = config.getString("help." + key);
        return text != null ? text : "";
    }

    /** Color de la sección "colors"; si está mal escrito usa el de respaldo. */
    public TextColor color(String key, TextColor fallback) {
        TextColor parsed = TextColor.fromHexString(config.getString("colors." + key, ""));
        return parsed != null ? parsed : fallback;
    }

    /** Tiempo restante en texto, o la palabra de "para siempre". */
    public String time(long expiresAt) {
        return Utils.formatRemaining(expiresAt, config.getString("words.forever", "para siempre"));
    }

    /** El motivo, o "sin motivo" si está vacío. */
    public String reason(String reason) {
        if (reason == null || reason.isBlank()) {
            return config.getString("words.no-reason", "sin motivo");
        }
        return reason;
    }
}