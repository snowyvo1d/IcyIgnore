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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class IgnoreManager {

    private final Plugin plugin;
    private final File file;

    // quien bloquea -> (bloqueado -> momento en que vence; 0 = para siempre)
    private final Map<UUID, Map<UUID, Long>> ignoring = new ConcurrentHashMap<>();

    // bloqueado -> quienes lo bloquearon (para filtrar el chat rápido)
    private final Map<UUID, Set<UUID>> ignoredBy = new ConcurrentHashMap<>();

    // Para no guardar el archivo mil veces seguidas
    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public IgnoreManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "ignored.yml");
    }

    /** Bloquea (o cambia el tiempo). Devuelve true si ya lo tenía bloqueado. */
    public boolean put(UUID player, UUID target, long expiresAt) {
        boolean wasActive = isIgnoring(player, target);
        store(player, target, expiresAt);
        scheduleSave();
        return wasActive;
    }

    /** Desbloquea. Devuelve false si no lo tenía bloqueado. */
    public boolean remove(UUID player, UUID target) {
        Map<UUID, Long> targets = ignoring.get(player);
        if (targets == null) {
            return false;
        }
        Long previous = targets.remove(target);
        if (previous == null) {
            return false;
        }
        if (targets.isEmpty()) {
            ignoring.remove(player);
        }
        Set<UUID> blockers = ignoredBy.get(target);
        if (blockers != null) {
            blockers.remove(player);
            if (blockers.isEmpty()) {
                ignoredBy.remove(target);
            }
        }
        scheduleSave();
        return Utils.isActive(previous); // si ya había vencido, es como si no lo tuviera
    }

    /** ¿"player" tiene bloqueado (y vigente) a "target"? */
    public boolean isIgnoring(UUID player, UUID target) {
        Map<UUID, Long> targets = ignoring.get(player);
        if (targets == null) {
            return false;
        }
        Long expiresAt = targets.get(target);
        return expiresAt != null && Utils.isActive(expiresAt);
    }

    /** Quiénes tienen bloqueado ahora mismo a este jugador (lista vacía si nadie). */
    public List<UUID> activeBlockers(UUID target) {
        Set<UUID> blockers = ignoredBy.get(target);
        if (blockers == null || blockers.isEmpty()) {
            return List.of();
        }
        List<UUID> result = new ArrayList<>(blockers.size());
        for (UUID id : blockers) {
            if (isIgnoring(id, target)) {
                result.add(id);
            }
        }
        return result;
    }

    /** Bloqueos vigentes de un jugador: bloqueado -> momento en que vence. */
    public Map<UUID, Long> activeList(UUID player) {
        Map<UUID, Long> targets = ignoring.get(player);
        if (targets == null) {
            return Map.of();
        }
        Map<UUID, Long> result = new HashMap<>();
        targets.forEach((id, expiresAt) -> {
            if (Utils.isActive(expiresAt)) {
                result.put(id, expiresAt);
            }
        });
        return result;
    }

    /** Borra los bloqueos vencidos (lo llama una tarea cada minuto). */
    public void purgeExpired() {
        for (Map.Entry<UUID, Map<UUID, Long>> outer : ignoring.entrySet()) {
            for (Map.Entry<UUID, Long> inner : outer.getValue().entrySet()) {
                if (!Utils.isActive(inner.getValue())) {
                    remove(outer.getKey(), inner.getKey());
                }
            }
        }
    }

    // ---------- Guardado y carga ----------

    private void store(UUID player, UUID target, long expiresAt) {
        ignoring.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(target, expiresAt);
        ignoredBy.computeIfAbsent(target, k -> ConcurrentHashMap.newKeySet()).add(player);
    }

    /** Lee el archivo al encender el servidor. */
    public void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            try {
                UUID player = UUID.fromString(key);
                if (yaml.isList(key)) {
                    // Formato de la versión anterior (sin tiempos): era para siempre
                    for (String text : yaml.getStringList(key)) {
                        store(player, UUID.fromString(text), 0L);
                    }
                    continue;
                }
                ConfigurationSection section = yaml.getConfigurationSection(key);
                if (section == null) {
                    continue;
                }
                for (String targetKey : section.getKeys(false)) {
                    long expiresAt = section.getLong(targetKey);
                    if (Utils.isActive(expiresAt)) {
                        store(player, UUID.fromString(targetKey), expiresAt);
                    }
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Línea dañada en ignored.yml, la salto: " + key);
            }
        }
    }

    /** Guarda dentro de 5 segundos y en segundo plano; varios cambios juntos hacen un solo guardado. */
    private void scheduleSave() {
        if (savePending.compareAndSet(false, true)) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                savePending.set(false);
                writeFile();
            }, 100L);
        }
    }

    /** Guarda ahora mismo (se usa al apagar el plugin). */
    public void saveNow() {
        writeFile();
    }

    private synchronized void writeFile() {
        YamlConfiguration yaml = new YamlConfiguration();
        ignoring.forEach((player, targets) -> targets.forEach((target, expiresAt) -> {
            if (Utils.isActive(expiresAt)) {
                yaml.set(player + "." + target, expiresAt);
            }
        }));
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar ignored.yml: " + e.getMessage());
        }
    }
}