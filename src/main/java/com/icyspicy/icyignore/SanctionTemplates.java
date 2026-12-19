package com.icyspicy.icyignore;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

/** Las plantillas de sanción del config.yml (sanction-templates): tiempo y motivo ya definidos. */
public final class SanctionTemplates {

    /** minutes = 0 significa para siempre. */
    public record Template(String name, long minutes, String reason) { }

    private SanctionTemplates() { }

    /** Busca una plantilla por su nombre (sin importar mayúsculas), o null si no existe. */
    public static Template find(Messages messages, String name) {
        ConfigurationSection all = messages.config().getConfigurationSection("sanction-templates");
        if (all == null) {
            return null;
        }
        for (String key : all.getKeys(false)) {
            if (key.equalsIgnoreCase(name)) {
                ConfigurationSection template = all.getConfigurationSection(key);
                if (template == null) {
                    return null;
                }
                return new Template(key, Math.max(0, template.getLong("minutes", 0)), template.getString("reason", key));
            }
        }
        return null;
    }

    /** Nombres de todas las plantillas (para el autocompletado). */
    public static List<String> names(Messages messages) {
        ConfigurationSection all = messages.config().getConfigurationSection("sanction-templates");
        return all == null ? List.of() : new ArrayList<>(all.getKeys(false));
    }
}