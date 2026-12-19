package com.icyspicy.icyignore;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.Bukkit;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Guarda los reportes para que el staff los vea aunque no estuviera conectado. */
public final class ReportStore {

    /** Un reporte. Es inmutable: al cerrarlo se crea una copia con el estado nuevo. */
    public record Report(int id, long time, UUID reporterId, String reporterName,
                         UUID targetId, String targetName, String reason,
                         List<ChatHistory.Entry> context,
                         boolean open, String closedBy, long closedAt, String note) {

        Report closed(String by, String closeNote) {
            return new Report(id, time, reporterId, reporterName, targetId, targetName, reason,
                    context, false, by, System.currentTimeMillis(), closeNote);
        }
    }

    private final Plugin plugin;
    private final File file;
    private final Map<Integer, Report> reports = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public ReportStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "reports.yml");
    }

    public Report add(UUID reporterId, String reporterName, UUID targetId, String targetName,
                      String reason, List<ChatHistory.Entry> context) {
        int id = nextId.getAndIncrement();
        Report report = new Report(id, System.currentTimeMillis(), reporterId, reporterName,
                targetId, targetName, reason, List.copyOf(context), true, "", 0L, "");
        reports.put(id, report);
        scheduleSave();
        return report;
    }

    public Report get(int id) {
        return reports.get(id);
    }

    /** Reportes abiertos, del más nuevo al más viejo. */
    public List<Report> open() {
        return reports.values().stream()
                .filter(Report::open)
                .sorted(Comparator.comparingLong(Report::time).reversed())
                .toList();
    }

    public List<Report> openFor(UUID target) {
        return reports.values().stream()
                .filter(r -> r.open() && r.targetId().equals(target))
                .sorted(Comparator.comparingLong(Report::time).reversed())
                .toList();
    }

    /** Todos los reportes (abiertos y cerrados) contra un jugador, del más nuevo al más viejo. */
    public List<Report> allFor(UUID target) {
        return reports.values().stream()
                .filter(r -> r.targetId().equals(target))
                .sorted(Comparator.comparingLong(Report::time).reversed())
                .toList();
    }

    public int openCount() {
        return (int) reports.values().stream().filter(Report::open).count();
    }

    /** Busca el UUID de un jugador reportado a partir de su nombre (sin importar mayúsculas). */
    public UUID findTargetByName(String name) {
        for (Report r : reports.values()) {
            if (r.targetName().equalsIgnoreCase(name)) {
                return r.targetId();
            }
        }
        return null;
    }

    public boolean close(int id, String by, String note) {
        Report current = reports.get(id);
        if (current == null || !current.open()) {
            return false;
        }
        boolean done = reports.replace(id, current, current.closed(by, note));
        if (done) {
            scheduleSave();
        }
        return done;
    }

    /** Cierra todos los reportes abiertos contra un jugador. Devuelve cuántos cerró. */
    public int closeAllFor(UUID target, String by, String note) {
        int count = 0;
        for (Report r : openFor(target)) {
            if (close(r.id(), by, note)) {
                count++;
            }
        }
        return count;
    }

    /** Borra los reportes cerrados hace más de maxAgeMs. */
    public void purgeClosed(long maxAgeMs) {
        long limit = System.currentTimeMillis() - maxAgeMs;
        if (reports.values().removeIf(r -> !r.open() && r.closedAt() < limit)) {
            scheduleSave();
        }
    }

    public void load() {
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        int maxId = 0;
        ConfigurationSection section = yaml.getConfigurationSection("reports");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    ConfigurationSection r = section.getConfigurationSection(key);
                    if (r == null) {
                        continue;
                    }
                    int id = Integer.parseInt(key);
                    List<ChatHistory.Entry> context = new ArrayList<>();
                    for (String line : r.getStringList("context")) {
                        String[] parts = line.split("\\|", 3);
                        if (parts.length == 3) {
                            context.add(new ChatHistory.Entry(
                                    Long.parseLong(parts[0]), parts[2], parts[1].equals("1")));
                        }
                    }
                    reports.put(id, new Report(id, r.getLong("time"),
                            UUID.fromString(r.getString("reporter", "")), r.getString("reporter-name", "?"),
                            UUID.fromString(r.getString("target", "")), r.getString("target-name", "?"),
                            r.getString("reason", ""), List.copyOf(context),
                            r.getBoolean("open", true), r.getString("closed-by", ""),
                            r.getLong("closed-at"), r.getString("note", "")));
                    maxId = Math.max(maxId, id);
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("Reporte dañado en reports.yml, lo salto: " + key);
                }
            }
        }
        nextId.set(Math.max(yaml.getInt("next-id", 1), maxId + 1));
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
        yaml.set("next-id", nextId.get());
        for (Report r : reports.values()) {
            String base = "reports." + r.id() + ".";
            yaml.set(base + "time", r.time());
            yaml.set(base + "reporter", r.reporterId().toString());
            yaml.set(base + "reporter-name", r.reporterName());
            yaml.set(base + "target", r.targetId().toString());
            yaml.set(base + "target-name", r.targetName());
            yaml.set(base + "reason", r.reason());
            yaml.set(base + "open", r.open());
            yaml.set(base + "closed-by", r.closedBy());
            yaml.set(base + "closed-at", r.closedAt());
            yaml.set(base + "note", r.note());
            List<String> context = new ArrayList<>();
            for (ChatHistory.Entry e : r.context()) {
                context.add(e.time() + "|" + (e.cancelled() ? "1" : "0") + "|"
                        + e.text().replaceAll("[\\r\\n]+", " "));
            }
            yaml.set(base + "context", context);
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar reports.yml: " + e.getMessage());
        }
    }
}