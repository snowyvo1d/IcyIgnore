package com.icyspicy.icyignore;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Recuerda los últimos mensajes del chat de cada jugador para adjuntarlos a los reportes. */
public final class ChatHistory implements Listener {

    /** Un mensaje guardado. "cancelled" = el filtro o el mute lo bloquearon. */
    public record Entry(long time, String text, boolean cancelled) { }

    private final Messages messages;
    private final Map<UUID, ArrayDeque<Entry>> history = new ConcurrentHashMap<>();

    public ChatHistory(Messages messages) {
        this.messages = messages;
    }

    // MONITOR: vemos el resultado final, incluso de los mensajes cancelados por otros handlers.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(AsyncChatEvent event) {
        int max = messages.config().getInt("report.context-messages", 8);
        if (max <= 0) {
            return;
        }
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        boolean cancelled = event.isCancelled();
        long now = System.currentTimeMillis();

        // compute() es atómico por clave: no hace falta synchronized.
        history.compute(event.getPlayer().getUniqueId(), (id, queue) -> {
            ArrayDeque<Entry> q = queue != null ? queue : new ArrayDeque<>();
            q.addLast(new Entry(now, text, cancelled));
            while (q.size() > max) {
                q.removeFirst();
            }
            return q;
        });
    }

    /** Últimos "limit" mensajes del jugador, del más viejo al más nuevo. */
    public List<Entry> recent(UUID player, int limit) {
        List<Entry> result = new ArrayList<>();
        history.computeIfPresent(player, (id, queue) -> {
            result.addAll(queue);
            return queue;
        });
        int from = Math.max(0, result.size() - limit);
        return new ArrayList<>(result.subList(from, result.size()));
    }

    /** Olvida mensajes viejos y jugadores sin mensajes. Se llama desde la tarea periódica. */
    public void purge() {
        long maxAgeMs = messages.config().getLong("report.context-max-age-minutes", 30L) * 60_000L;
        long limit = System.currentTimeMillis() - maxAgeMs;
        for (UUID id : history.keySet()) {
            history.computeIfPresent(id, (key, queue) -> {
                queue.removeIf(entry -> entry.time() < limit);
                return queue.isEmpty() ? null : queue;
            });
        }
    }
}