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

public final class MuteCommand implements TabExecutor {

    private final MuteManager mutes;
    private final Messages messages;
    private final ReportStore reportStore;
    private final HistoryStore history;

    public MuteCommand(MuteManager mutes, Messages messages, ReportStore reportStore, HistoryStore history) {
        this.mutes = mutes;
        this.messages = messages;
        this.reportStore = reportStore;
        this.history = history;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Este mismo archivo atiende /mute y /unmute; miramos cuál se escribió
        if (command.getName().toLowerCase(Locale.ROOT).equals("unmute")) {
            return unmute(sender, args);
        }
        return mute(sender, args);
    }

    private boolean mute(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.get("mute.usage"));
            return true;
        }
        if (args[0].equalsIgnoreCase("list")) {
            showList(sender);
            return true;
        }

        // /mute <jugador> [plantilla | tiempo] [motivo...]
        long minutes = 0;
        int reasonStart = 1;
        String templateReason = null;
        if (args.length >= 2) {
            SanctionTemplates.Template template = SanctionTemplates.find(messages, args[1]);
            if (template != null) {
                // Plantilla: ya trae el tiempo y el motivo
                minutes = template.minutes();
                templateReason = template.reason();
                reasonStart = 2;
            } else {
                long parsed = Utils.parseMinutes(args[1]);
                if (parsed >= 0) {
                    minutes = parsed;
                    reasonStart = 2;
                } else if (!args[1].isEmpty() && Character.isDigit(args[1].charAt(0))) {
                    // Empieza con número pero no se entiende (por ejemplo "30min"):
                    // mejor avisar que mutear para siempre por un error de escritura
                    sender.sendMessage(messages.get("general.invalid-duration"));
                    return true;
                }
            }
        }
        String extra = Utils.joinArgs(args, reasonStart);
        String reason = templateReason == null ? extra
                : extra.isBlank() ? templateReason : templateReason + " - " + extra;

        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            sender.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }
        if (Exemptions.isExempt(target)) {
            sender.sendMessage(messages.get("mute.exempt"));
            return true;
        }

        String name = target.getName() != null ? target.getName() : args[0];
        long expiresAt = Utils.expiresAt(minutes);
        String time = messages.time(expiresAt);
        String shownReason = messages.reason(reason);

        boolean updated = mutes.mute(target.getUniqueId(), new MuteManager.Mute(expiresAt, reason, sender.getName()));
        history.log(target.getUniqueId(), HistoryStore.Type.MUTE, sender.getName(), time + " - " + shownReason);
        sender.sendMessage(messages.get(updated ? "mute.updated" : "mute.muted",
                "player", name, "time", time, "reason", shownReason));

        // Los reportes abiertos contra este jugador ya quedaron atendidos: los cerramos
        int closed = reportStore.closeAllFor(target.getUniqueId(), sender.getName(), "Muteado: " + shownReason);
        if (closed > 0) {
            sender.sendMessage(messages.get("mute.reports-closed",
                    "count", String.valueOf(closed), "player", name));
        }

        // Si está conectado, le avisamos y le sonamos el "¡shhh!"
        Player online = target.getPlayer();
        if (online != null) {
            online.sendMessage(messages.get("mute.you-were-muted", "time", time, "reason", shownReason));
            MuteSound.play(messages, online);
        }
        // El operador que lo muteó también lo escucha, como confirmación
        if (sender instanceof Player staff) {
            MuteSound.play(messages, staff);
        }

        // Y avisamos al resto del staff
        StaffAlerts.alert(messages, messages.get("staff.muted",
                "by", sender.getName(), "player", name, "time", time, "reason", shownReason), sender);
        return true;
    }

    private boolean unmute(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.get("mute.unmute-usage"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            sender.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }

        String name = target.getName() != null ? target.getName() : args[0];
        if (!mutes.unmute(target.getUniqueId())) {
            sender.sendMessage(messages.get("mute.not-muted", "player", name));
            return true;
        }
        history.log(target.getUniqueId(), HistoryStore.Type.UNMUTE, sender.getName(), "");
        sender.sendMessage(messages.get("mute.unmuted", "player", name));

        Player online = target.getPlayer();
        if (online != null) {
            online.sendMessage(messages.get("mute.you-were-unmuted"));
        }
        StaffAlerts.alert(messages, messages.get("staff.unmuted", "by", sender.getName(), "player", name), sender);
        return true;
    }

    private void showList(CommandSender sender) {
        Map<UUID, MuteManager.Mute> list = mutes.activeList();
        if (list.isEmpty()) {
            sender.sendMessage(messages.get("mute.list-empty"));
            return;
        }
        sender.sendMessage(messages.get("mute.list-header", "count", String.valueOf(list.size())));
        list.entrySet().stream()
                .map(entry -> new Row(Utils.nameOf(entry.getKey()), entry.getValue()))
                .sorted(Comparator.comparing(Row::name, String.CASE_INSENSITIVE_ORDER))
                .forEach(row -> sender.sendMessage(messages.get("mute.list-entry",
                        "player", row.name(),
                        "time", messages.time(row.mute().expiresAt()),
                        "reason", messages.reason(row.mute().reason()),
                        "by", row.mute().by().isBlank() ? "?" : row.mute().by())));
    }

    private record Row(String name, MuteManager.Mute mute) { }

    /** Autocompletado con Tab. En /mute: jugador -> tiempo o plantilla. En /unmute: los muteados. */
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean isUnmute = command.getName().equalsIgnoreCase("unmute");

        if (args.length == 1) {
            if (isUnmute) {
                return Utils.match(args[0], mutes.activeList().keySet().stream().map(Utils::nameOf));
            }
            return Utils.match(args[0], Stream.concat(Stream.of("list"),
                    Bukkit.getOnlinePlayers().stream().map(Player::getName)));
        }
        if (args.length == 2 && !isUnmute && !args[0].equalsIgnoreCase("list")) {
            return Utils.match(args[1], Stream.concat(Utils.DURATION_SUGGESTIONS.stream(),
                    SanctionTemplates.names(messages).stream()));
        }
        return List.of();
    }
}