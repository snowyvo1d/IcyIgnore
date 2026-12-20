package com.icyspicy.icyignore;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scoreboard.Team;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ChatListener implements Listener {

    private static final List<String> DEFAULT_WHISPER = List.of("msg", "tell", "w", "whisper", "m", "pm");
    private static final List<String> DEFAULT_REPLY = List.of("r", "reply");

    // Comandos de mensajes, leídos del config una sola vez (se vuelven a leer con /icy reload)
    private volatile Set<String> whisperCommands = Set.copyOf(DEFAULT_WHISPER);
    private volatile Set<String> replyCommands = Set.copyOf(DEFAULT_REPLY);

    private final IgnoreManager ignores;
    private final MuteManager mutes;
    private final Messages messages;
    private final ChatFilter filter;

    /** Con quién habló cada jugador por última vez (para saber a quién va un /r). */
    private final Map<UUID, UUID> partners = new ConcurrentHashMap<>();

    public ChatListener(IgnoreManager ignores, MuteManager mutes, Messages messages, ChatFilter filter) {
        this.ignores = ignores;
        this.mutes = mutes;
        this.messages = messages;
        this.filter = filter;
        reload();
    }

    /** Lee del config la lista de comandos de mensajes privados (al encender y con /icy reload). */
    public void reload() {
        whisperCommands = readCommands("blocking.whisper-commands", DEFAULT_WHISPER);
        replyCommands = readCommands("blocking.reply-commands", DEFAULT_REPLY);
    }

    private Set<String> readCommands(String path, List<String> defaults) {
        List<String> configured = messages.config().getStringList(path);
        Set<String> result = new HashSet<>();
        for (String entry : configured.isEmpty() ? defaults : configured) {
            result.add(entry.trim().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(result);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChatMuted(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        MuteManager.Mute mute = mutes.activeMute(sender.getUniqueId());
        if (mute == null || Exemptions.isExempt(sender)) {
            return;
        }
        event.setCancelled(true);
        sender.sendMessage(mutedNotice(mute));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChatIgnored(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        List<UUID> blockers = ignores.activeBlockers(sender.getUniqueId());
        if (blockers.isEmpty() || Exemptions.isExempt(sender)) {
            return;
        }
        for (UUID id : blockers) {
            Player viewer = Bukkit.getPlayer(id);
            if (viewer != null) {
                event.viewers().remove(viewer);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        partners.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String raw = event.getMessage().substring(1);
        String label = raw.split(" ", 2)[0].toLowerCase(Locale.ROOT);

        // Quitamos cualquier prefijo de plugin: "minecraft:msg", "essentials:msg"...
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }

        boolean whisper = whisperCommands.contains(label);
        boolean reply = replyCommands.contains(label);
        boolean emote = label.equals("me");
        boolean team = label.equals("teammsg") || label.equals("tm");
        if (!(whisper || reply || emote || team)) {
            return;
        }

        Player player = event.getPlayer();
        if (Exemptions.isExempt(player)) {
            return;
        }

        MuteManager.Mute mute = mutes.activeMute(player.getUniqueId());
        if (mute != null) {
            event.setCancelled(true);
            player.sendMessage(mutedNotice(mute));
            return;
        }

        // Partimos el comando: en /msg el texto va en la posición 2 ("/msg jugador texto"), en los demás en la 1
        String[] parts = whisper ? raw.split(" ", 3) : raw.split(" ", 2);
        int textIndex = whisper ? 2 : 1;

        // Filtro de palabras: lo que se escribe por estos comandos también se revisa
        if (parts.length > textIndex && !parts[textIndex].isBlank()) {
            ChatFilter.Verdict verdict = filter.inspect(player, parts[textIndex]);
            if (verdict.blocked()) {
                event.setCancelled(true);
                player.sendMessage(messages.get(verdict.messageKey()));
                return;
            }
            if (!verdict.text().equals(parts[textIndex])) {
                // Había una palabra a censorear: el comando sigue, pero con el texto ya censurado
                parts[textIndex] = verdict.text();
                event.setMessage("/" + String.join(" ", parts));
            }
        }

        if (whisper) {
            handleWhisper(event, parts);
        } else if (reply) {
            handleReply(event, parts);
        } else if (emote) {
            handleEmote(event, parts);
        } else {
            handleTeam(event, parts);
        }
    }

    private Component mutedNotice(MuteManager.Mute mute) {
        return messages.get("mute.you-are-muted",
                "time", messages.time(mute.expiresAt()),
                "reason", messages.reason(mute.reason()));
    }

    /** Mensaje privado falso para que quien fue bloqueado no note nada. */
    private void echoOutgoing(Player sender, Player target, String text) {
        sender.sendMessage(Component.translatable("commands.message.display.outgoing",
                        target.displayName(), Component.text(text))
                .color(NamedTextColor.GRAY)
                .decorate(TextDecoration.ITALIC));
    }

    private void handleWhisper(PlayerCommandPreprocessEvent event, String[] parts) {
        if (parts.length < 3) {
            return;
        }
        Player sender = event.getPlayer();
        Player target = Bukkit.getPlayerExact(parts[1]);
        if (target == null) {
            return;
        }
        if (ignores.isIgnoring(target.getUniqueId(), sender.getUniqueId())) {
            event.setCancelled(true);
            echoOutgoing(sender, target, parts[2]);
            return;
        }
        // La conversación sigue: recordamos a quién iría un /r de cada lado
        partners.put(sender.getUniqueId(), target.getUniqueId());
        partners.put(target.getUniqueId(), sender.getUniqueId());
    }

    private void handleReply(PlayerCommandPreprocessEvent event, String[] parts) {
        if (parts.length < 2 || parts[1].isBlank()) {
            return;
        }
        Player sender = event.getPlayer();
        UUID partnerId = partners.get(sender.getUniqueId());
        if (partnerId == null) {
            return;
        }
        Player target = Bukkit.getPlayer(partnerId);
        if (target == null || !ignores.isIgnoring(partnerId, sender.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        echoOutgoing(sender, target, parts[1]);
    }

    private void handleEmote(PlayerCommandPreprocessEvent event, String[] parts) {
        if (parts.length < 2 || parts[1].isBlank()) {
            return;
        }
        Player sender = event.getPlayer();
        List<UUID> blockers = ignores.activeBlockers(sender.getUniqueId());
        if (blockers.isEmpty()) {
            return;
        }
        event.setCancelled(true);
        Component line = Component.translatable("chat.type.emote",
                sender.displayName(), Component.text(parts[1]));
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!blockers.contains(online.getUniqueId())) {
                online.sendMessage(line);
            }
        }
        Bukkit.getConsoleSender().sendMessage(line);
    }

    private void handleTeam(PlayerCommandPreprocessEvent event, String[] parts) {
        if (parts.length < 2 || parts[1].isBlank()) {
            return;
        }
        Player sender = event.getPlayer();
        List<UUID> blockers = ignores.activeBlockers(sender.getUniqueId());
        if (blockers.isEmpty()) {
            return;
        }
        Team team = sender.getScoreboard().getEntryTeam(sender.getName());
        if (team == null) {
            return; // sin equipo: que el juego muestre su propio error
        }
        event.setCancelled(true);

        Component teamName = team.displayName();
        Component text = Component.text(parts[1]);
        sender.sendMessage(Component.translatable("chat.type.team.sent",
                teamName, sender.displayName(), text));

        Component received = Component.translatable("chat.type.team.text",
                teamName, sender.displayName(), text);
        for (String entry : team.getEntries()) {
            Player member = Bukkit.getPlayerExact(entry);
            if (member == null || member.equals(sender) || blockers.contains(member.getUniqueId())) {
                continue;
            }
            member.sendMessage(received);
        }
        Bukkit.getConsoleSender().sendMessage(received);
    }
}