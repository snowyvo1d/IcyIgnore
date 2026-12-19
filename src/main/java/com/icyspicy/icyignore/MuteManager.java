package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MuteManager {

    /** Datos de un muteo: cuándo termina (0 = nunca), el motivo (puede estar vacío) y quién lo puso. */
    public record Mute(long expiresAt, String reason, String by) { }

    private final Plugin plugin;
    private final File file;

    private final Map<UUID, Mute> muted = new ConcurrentHashMap<>();

    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public MuteManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "muted.yml");
    }

    /** Mutea (o cambia el tiempo y el motivo). Devuelve true si ya estaba muteado. */
    public boolean mute(UUID id, Mute mute) {
        Mute previous = muted.put(id, mute);
        scheduleSave();
        return previous != null && Utils.isActive(previous.expiresAt());
    }

    /** Quita el muteo. Devuelve false si no estaba muteado. */
    public boolean unmute(UUID id) {
        Mute previous = muted.remove(id);
        if (previous == null) {
            return false;
        }
        scheduleSave();
        return Utils.isActive(previous.expiresAt());
    }

    /** El muteo vigente de un jugador, o null si no está muteado. */
    public Mute activeMute(UUID id) {
        Mute mute = muted.get(id);
        if (mute == null || !Utils.isActive(mute.expiresAt())) {
            return null;
        }
        return mute;
    }

    /** Muteos vigentes: jugador -> datos del muteo. */
    public Map<UUID, Mute> activeList() {
        Map<UUID, Mute> result = new HashMap<>();
        muted.forEach((id, mute) -> {
            if (Utils.isActive(mute.expiresAt())) {
                result.put(id, mute);
            }
        });
        return result;
    }

    /** Borra los muteos vencidos y devuelve a quiénes (para avisarles). */
    public List<UUID> purgeExpired() {
        List<UUID> expired = new ArrayList<>();
        muted.entrySet().removeIf(entry -> {
            if (Utils.isActive(entry.getValue().expiresAt())) {
                return false;
            }
            expired.add(entry.getKey());
            return true;
        });
        if (!expired.isEmpty()) {
            scheduleSave();
        }
        return expired;
    }

    // ---------- Guardado y carga ----------

    public void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                ConfigurationSection section = yaml.getConfigurationSection(key);
                Mute mute;
                if (section != null) {
                    mute = new Mute(section.getLong("expires"), section.getString("reason", ""), section.getString("by", ""));
                } else {
                    // Formato de la versión anterior: solo guardaba cuándo terminaba
                    mute = new Mute(yaml.getLong(key), "", "");
                }
                if (Utils.isActive(mute.expiresAt())) {
                    muted.put(id, mute);
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Línea dañada en muted.yml, la salto: " + key);
            }
        }
    }

    private void scheduleSave() {
        if (savePending.compareAndSet(false, true)) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                savePending.set(false);
                writeFile();
            }, 100L);
        }
    }

    public void saveNow() {
        writeFile();
    }

    private synchronized void writeFile() {
        YamlConfiguration yaml = new YamlConfiguration();
        muted.forEach((id, mute) -> {
            if (Utils.isActive(mute.expiresAt())) {
                yaml.set(id + ".expires", mute.expiresAt());
                yaml.set(id + ".reason", mute.reason());
                yaml.set(id + ".by", mute.by());
            }
        });
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar muted.yml: " + e.getMessage());
        }
    }
}