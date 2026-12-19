package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cuenta las infracciones de cada jugador y, si se pasa, lo mutea solo con un castigo cada vez mayor. */
public final class AutoSanction {

    private static final List<Integer> DEFAULT_STEPS = List.of(5, 15, 60, 1440);

    /** Lo que recordamos de cada jugador: sus infracciones recientes y sus muteos automáticos recientes. */
    private static final class State {
        final ArrayDeque<Long> strikes = new ArrayDeque<>();
        final ArrayDeque<Long> sanctions = new ArrayDeque<>();
    }

    private final Plugin plugin;
    private final MuteManager mutes;
    private final Messages messages;
    private final HistoryStore history;
    private final File file;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final AtomicBoolean savePending = new AtomicBoolean(false);

    public AutoSanction(Plugin plugin, MuteManager mutes, Messages messages, HistoryStore history) {
        this.plugin = plugin;
        this.mutes = mutes;
        this.messages = messages;
        this.history = history;
        this.file = new File(plugin.getDataFolder(), "auto-sanctions.yml");
    }

    /**
     * Anota una infracción. Se puede llamar desde cualquier hilo (el chat es asíncrono).
     * "infraction" es: blocked-word, advertising, repeated o too-fast.
     */
    public void record(Player player, String infraction) {
        FileConfiguration c = messages.config();
        if (!c.getBoolean("auto-sanction.enabled", true)
                || !c.getBoolean("auto-sanction.count." + infraction, !infraction.equals("too-fast"))) {
            return;
        }

        int threshold = Math.max(1, c.getInt("auto-sanction.strikes", 3));
        long windowMs = c.getLong("auto-sanction.window-seconds", 120L) * 1000L;
        long memoryMs = c.getLong("auto-sanction.memory-hours", 24L) * 3_600_000L;
        List<Integer> steps = c.getIntegerList("auto-sanction.mute-minutes");
        if (steps.isEmpty()) {
            steps = DEFAULT_STEPS;
        }

        long now = System.currentTimeMillis();
        State state = states.computeIfAbsent(player.getUniqueId(), k -> new State());
        int minutes;
        synchronized (state) {
            state.strikes.removeIf(time -> now - time > windowMs);
            state.strikes.addLast(now);
            if (state.strikes.size() < threshold) {
                return; // todavía no llega al límite
            }

            // Llegó al límite: empezamos a contar de nuevo y subimos un escalón de castigo
            state.strikes.clear();
            state.sanctions.removeIf(time -> now - time > memoryMs);
            int step = Math.min(state.sanctions.size(), steps.size() - 1);
            minutes = Math.max(1, steps.get(step));
            state.sanctions.addLast(now);
        }
        scheduleSave(); // el escalón nuevo se guarda para que sobreviva a un reinicio

        // El muteo se aplica en el hilo principal (aquí podríamos estar en el hilo del chat)
        UUID id = player.getUniqueId();
        int sanctionMinutes = minutes;
        String reason = c.getString("auto-sanction.reason", "Infracciones repetidas del chat");
        String by = c.getString("auto-sanction.by", "AutoMod");
        Bukkit.getScheduler().runTask(plugin, () -> muteAutomatically(id, sanctionMinutes, reason, by));
    }

    /**
     * Mutea a un jugador (conectado o no) en nombre del sistema: lo guarda, lo anota en el historial
     * y avisa al jugador y al staff. No pisa un muteo que ya sea igual o más largo. Solo en el hilo principal.
     */
    public void muteAutomatically(UUID id, int minutes, String reason, String by) {
        long expiresAt = Utils.expiresAt(minutes);
        MuteManager.Mute current = mutes.activeMute(id);
        if (current != null && (current.expiresAt() == 0 || current.expiresAt() >= expiresAt)) {
            return; // ya tiene un muteo igual o más largo
        }

        String time = messages.time(expiresAt);
        mutes.mute(id, new MuteManager.Mute(expiresAt, reason, by));
        history.log(id, HistoryStore.Type.AUTO_MUTE, by, time + " - " + reason);

        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            player.sendMessage(messages.get("mute.you-were-muted", "time", time, "reason", reason));
            MuteSound.play(messages, player);
        }
        StaffAlerts.alert(messages, messages.get("staff.auto-muted",
                "player", Utils.nameOf(id), "time", time, "reason", reason), null);
    }

    /** Olvida lo que ya venció (se llama cada minuto). */
    public void purge() {
        FileConfiguration c = messages.config();
        long now = System.currentTimeMillis();
        long windowMs = c.getLong("auto-sanction.window-seconds", 120L) * 1000L;
        long memoryMs = c.getLong("auto-sanction.memory-hours", 24L) * 3_600_000L;

        boolean[] changed = {false};
        states.entrySet().removeIf(entry -> {
            State state = entry.getValue();
            synchronized (state) {
                state.strikes.removeIf(time -> now - time > windowMs);
                if (state.sanctions.removeIf(time -> now - time > memoryMs)) {
                    changed[0] = true;
                }
                return state.strikes.isEmpty() && state.sanctions.isEmpty();
            }
        });
        if (changed[0]) {
            scheduleSave();
        }
    }

    // ---------- Guardado y carga ----------

    /** Recupera los escalones de castigo guardados (se llama al encender el plugin). */
    public void load() {
        if (!file.exists()) {
            return;
        }
        long memoryMs = messages.config().getLong("auto-sanction.memory-hours", 24L) * 3_600_000L;
        long now = System.currentTimeMillis();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                State state = new State();
                for (long time : yaml.getLongList(key)) {
                    if (now - time <= memoryMs) {
                        state.sanctions.addLast(time);
                    }
                }
                if (!state.sanctions.isEmpty()) {
                    states.put(id, state);
                }
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Línea dañada en auto-sanctions.yml, la salto: " + key);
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

    /** Guarda ahora mismo (se usa al apagar el plugin). */
    public void saveNow() {
        writeFile();
    }

    private synchronized void writeFile() {
        YamlConfiguration yaml = new YamlConfiguration();
        states.forEach((id, state) -> {
            List<Long> times;
            synchronized (state) {
                times = new ArrayList<>(state.sanctions);
            }
            if (!times.isEmpty()) {
                yaml.set(id.toString(), times);
            }
        });
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("No se pudo guardar auto-sanctions.yml: " + e.getMessage());
        }
    }
}