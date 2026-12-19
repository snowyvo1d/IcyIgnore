package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WarnStore {

    /** used = ya se contó para un muteo automático (no vuelve a sumar). */
    public record Warn(long time, String reason, String by, boolean used) { }

    private final Plugin plugin;
    private final File file;
    private final Map<UUID, List<Warn>> warns = new ConcurrentHashMap<>();
    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public WarnStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "warns.yml");
    }

    /** Agrega una advertencia y devuelve cuántas tiene activas ahora (contando la nueva). */
    public int add(UUID id, String reason, String by, long expireMs) {
        warns.computeIfAbsent(id, k -> new CopyOnWriteArrayList<>())
                .add(new Warn(System.currentTimeMillis(), clean(reason), clean(by), false));
        scheduleSave();
        return activeCount(id, expireMs);
    }

    /** Advertencias que cuentan: no usadas y no caducadas (expireMs <= 0 = nunca caducan). */
    public int activeCount(UUID id, long expireMs) {
        List<Warn> list = warns.get(id);
        if (list == null) {
            return 0;
        }
        long now = System.currentTimeMillis();
        int count = 0;
        for (Warn warn : list) {
            if (isActive(warn, now, expireMs)) {
                count++;
            }
        }
        return count;
    }

    /** Marca como usadas las advertencias activas (después de aplicar el muteo). */
    public void consumeActive(UUID id, long expireMs) {
        List<Warn> list = warns.get(id);
        if (list == null) {
            return;
        }
        long now = System.currentTimeMillis();
        list.replaceAll(w -> isActive(w, now, expireMs) ? new Warn(w.time(), w.reason(), w.by(), true) : w);
        scheduleSave();
    }

    /** Quita la advertencia activa más reciente. Devuelve false si no había ninguna. */
    public boolean removeLast(UUID id, long expireMs) {
        List<Warn> list = warns.get(id);
        if (list == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (isActive(list.get(i), now, expireMs)) {
                list.remove(i);
                scheduleSave();
                return true;
            }
        }
        return false;
    }

    /** Borra las advertencias más viejas que maxAgeMs. */
    public void purge(long maxAgeMs) {
        long limit = System.currentTimeMillis() - maxAgeMs;
        boolean changed = false;
        for (List<Warn> list : warns.values()) {
            if (list.removeIf(w -> w.time() < limit)) {
                changed = true;
            }
        }
        warns.values().removeIf(List::isEmpty);
        if (changed) {
            scheduleSave();
        }
    }

    private static boolean isActive(Warn warn, long now, long expireMs) {
        return !warn.used() && (expireMs <= 0 || now - warn.time() < expireMs);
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
                List<Warn> list = new CopyOnWriteArrayList<>();
                for (String line : yaml.getStringList(key)) {
                    String[] parts = line.split("\\|", 4);
                    if (parts.length == 4) {
                        list.add(new Warn(Long.parseLong(parts[0]), parts[3], parts[2], parts[1].equals("1")));
                    }
                }
                if (!list.isEmpty()) {
                    warns.put(id, list);
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Línea dañada en warns.yml, la salto: " + key);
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
        warns.forEach((id, list) -> {
            if (list.isEmpty()) {
                return;
            }
            yaml.set(id.toString(), list.stream()
                    .map(w -> w.time() + "|" + (w.used() ? "1" : "0") + "|" + w.by() + "|" + w.reason())
                    .toList());
        });
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar warns.yml: " + e.getMessage());
        }
    }
}