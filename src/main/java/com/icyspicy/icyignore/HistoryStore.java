package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** Registro de todo lo que le pasó a cada jugador (mutes, advertencias, sanciones automáticas). */
public final class HistoryStore {

    public enum Type { MUTE, UNMUTE, AUTO_MUTE, WARN, UNWARN }

    public record Entry(long time, Type type, String by, String detail) { }

    private static final int MAX_PER_PLAYER = 100;

    private final Plugin plugin;
    private final File file;
    private final Map<UUID, List<Entry>> entries = new ConcurrentHashMap<>();
    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public HistoryStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "history.yml");
    }

    public void log(UUID target, Type type, String by, String detail) {
        List<Entry> list = entries.computeIfAbsent(target, k -> new CopyOnWriteArrayList<>());
        list.add(new Entry(System.currentTimeMillis(), type, clean(by), clean(detail)));
        while (list.size() > MAX_PER_PLAYER) {
            list.remove(0); // se borra lo más viejo
        }
        scheduleSave();
    }

    /** Copia de los registros de un jugador (del más viejo al más nuevo). */
    public List<Entry> get(UUID target) {
        List<Entry> list = entries.get(target);
        return list == null ? List.of() : new ArrayList<>(list);
    }

    /** Borra los registros más viejos que maxAgeMs. */
    public void purge(long maxAgeMs) {
        long limit = System.currentTimeMillis() - maxAgeMs;
        boolean changed = false;
        for (List<Entry> list : entries.values()) {
            if (list.removeIf(e -> e.time() < limit)) {
                changed = true;
            }
        }
        entries.values().removeIf(List::isEmpty);
        if (changed) {
            scheduleSave();
        }
    }

    private static String clean(String text) {
        return text.replace('|', '/').replaceAll("[\\r\\n]+", " ");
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
                List<Entry> list = new CopyOnWriteArrayList<>();
                for (String line : yaml.getStringList(key)) {
                    String[] parts = line.split("\\|", 4);
                    if (parts.length == 4) {
                        list.add(new Entry(Long.parseLong(parts[0]), Type.valueOf(parts[1]), parts[2], parts[3]));
                    }
                }
                if (!list.isEmpty()) {
                    entries.put(id, list);
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Línea dañada en history.yml, la salto: " + key);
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
        entries.forEach((id, list) -> {
            if (list.isEmpty()) {
                return;
            }
            yaml.set(id.toString(), list.stream()
                    .map(e -> e.time() + "|" + e.type().name() + "|" + e.by() + "|" + e.detail())
                    .toList());
        });
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar history.yml: " + e.getMessage());
        }
    }
}