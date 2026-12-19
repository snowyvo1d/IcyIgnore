package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

public final class IgnoreCommand implements TabExecutor {

    private final IgnoreManager manager;
    private final Messages messages;

    public IgnoreCommand(IgnoreManager manager, Messages messages) {
        this.manager = manager;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.get("general.only-players"));
            return true;
        }

        if (args.length == 0) {
            player.sendMessage(messages.get("ignore.usage"));
            return true;
        }
        if (args[0].equalsIgnoreCase("list")) {
            showList(player);
            return true;
        }

        // Formas válidas:
        //   /ignore <jugador>              -> bloquear para siempre
        //   /ignore <jugador> <tiempo>     -> bloquear por un tiempo
        //   /ignore <jugador> on [tiempo]  -> bloquear (con tiempo opcional)
        //   /ignore <jugador> off          -> desbloquear
        String second = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "on";
        String mode;
        String timeText = null;
        if (second.equals("on") || second.equals("off")) {
            mode = second;
            if (args.length >= 3) {
                timeText = args[2];
            }
        } else if (args.length == 2) {
            mode = "on";
            timeText = args[1];
        } else {
            player.sendMessage(messages.get("ignore.usage"));
            return true;
        }

        // Tiempo (solo al bloquear). Sin tiempo = para siempre
        long minutes = 0;
        if (timeText != null) {
            if (mode.equals("off")) {
                player.sendMessage(messages.get("ignore.usage"));
                return true;
            }
            minutes = Utils.parseMinutes(timeText);
            if (minutes < 0) {
                player.sendMessage(messages.get("general.invalid-duration"));
                return true;
            }
        }

        // Buscamos al jugador (conectado, o que ya haya entrado antes al servidor)
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            player.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(messages.get("ignore.self"));
            return true;
        }

        String name = target.getName() != null ? target.getName() : args[0];
        if (mode.equals("on")) {
            block(player, target, name, minutes);
        } else {
            unblock(player, target, name);
        }
        return true;
    }

    private void block(Player player, OfflinePlayer target, String name, long minutes) {
        if (Exemptions.isExempt(target)) {
            player.sendMessage(messages.get("ignore.exempt"));
            return;
        }
        long expiresAt = Utils.expiresAt(minutes);
        boolean updated = manager.put(player.getUniqueId(), target.getUniqueId(), expiresAt);
        player.sendMessage(messages.get(updated ? "ignore.updated" : "ignore.blocked",
                "player", name, "time", messages.time(expiresAt)));

        // Si mucha gente bloquea a la misma persona, avisamos al staff (solo una vez, al llegar al número)
        if (!updated) {
            int threshold = messages.config().getInt("staff-alerts.block-threshold", 3);
            if (threshold > 0 && manager.activeBlockers(target.getUniqueId()).size() == threshold) {
                StaffAlerts.alert(messages, messages.get("staff.many-blocks",
                        "player", name, "count", String.valueOf(threshold)), null);
            }
        }
    }

    private void unblock(Player player, OfflinePlayer target, String name) {
        boolean removed = manager.remove(player.getUniqueId(), target.getUniqueId());
        player.sendMessage(messages.get(removed ? "ignore.unblocked" : "ignore.not-blocked", "player", name));
    }

    private void showList(Player player) {
        Map<UUID, Long> list = manager.activeList(player.getUniqueId());
        if (list.isEmpty()) {
            player.sendMessage(messages.get("ignore.list-empty"));
            return;
        }
        player.sendMessage(messages.get("ignore.list-header", "count", String.valueOf(list.size())));
        list.entrySet().stream()
                .map(entry -> new Row(Utils.nameOf(entry.getKey()), entry.getValue()))
                .sorted(Comparator.comparing(Row::name, String.CASE_INSENSITIVE_ORDER))
                .forEach(row -> player.sendMessage(messages.get("ignore.list-entry",
                        "player", row.name(), "time", messages.time(row.expiresAt()))));
    }

    private record Row(String name, long expiresAt) { }

    /** Autocompletado con Tab: jugador -> on/off/tiempo -> tiempo. */
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return Utils.match(args[0], Stream.concat(Stream.of("list"),
                    Bukkit.getOnlinePlayers().stream().map(Player::getName)));
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("list")) {
            return Utils.match(args[1], Stream.concat(Stream.of("on", "off"),
                    Utils.DURATION_SUGGESTIONS.stream()));
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("on")) {
            return Utils.match(args[2], Utils.DURATION_SUGGESTIONS.stream());
        }
        return List.of();
    }
}