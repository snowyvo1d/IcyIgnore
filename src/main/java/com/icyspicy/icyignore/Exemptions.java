package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class Exemptions {

    // Cuentas inbloqueables, leídas del config.yml (bypass.uuids)
    private static volatile Set<UUID> bypass = Set.of();

    private Exemptions() { }

    /** Lee la lista del config. Se llama al encender el plugin y con /icy reload. */
    public static void load(FileConfiguration config) {
        Set<UUID> result = new HashSet<>();
        for (String text : config.getStringList("bypass.uuids")) {
            UUID id = parse(text);
            if (id != null) {
                result.add(id);
            } else if (!text.isBlank()) {
                Bukkit.getLogger().warning("[IcyIgnore] UUID no válido en bypass.uuids: " + text);
            }
        }
        bypass = Set.copyOf(result);
    }

    /** ¿Es inbloqueable? Lo es si es operador, está en la lista del config o tiene el permiso icyignore.bypass. */
    public static boolean isExempt(OfflinePlayer player) {
        if (bypass.contains(player.getUniqueId()) || player.isOp()) {
            return true;
        }
        Player online = player.getPlayer(); // solo existe si está conectado
        return online != null && online.hasPermission("icyignore.bypass");
    }

    /** Acepta el UUID con guiones o sin ellos. Devuelve null si no es válido. */
    private static UUID parse(String text) {
        String clean = text.trim();
        if (clean.length() == 32) {
            clean = clean.substring(0, 8) + "-" + clean.substring(8, 12) + "-" + clean.substring(12, 16)
                    + "-" + clean.substring(16, 20) + "-" + clean.substring(20);
        }
        try {
            return UUID.fromString(clean);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}