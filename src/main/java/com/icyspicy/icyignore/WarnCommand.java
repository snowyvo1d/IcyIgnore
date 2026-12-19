package com.icyspicy.icyignore;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

public final class WarnCommand implements TabExecutor {

    private final WarnStore warns;
    private final HistoryStore history;
    private final AutoSanction autoSanction;
    private final Messages messages;

    public WarnCommand(WarnStore warns, HistoryStore history, AutoSanction autoSanction, Messages messages) {
        this.warns = warns;
        this.history = history;
        this.autoSanction = autoSanction;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Este mismo archivo atiende /warn y /unwarn
        if (command.getName().equalsIgnoreCase("unwarn")) {
            return unwarn(sender, args);
        }
        return warn(sender, args);
    }

    private boolean warn(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.get("warn.usage"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            sender.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }
        if (Exemptions.isExempt(target)) {
            sender.sendMessage(messages.get("warn.exempt"));
            return true;
        }

        // El motivo es una plantilla (/warn Alex spam) o texto libre
        String reason;
        SanctionTemplates.Template template = args.length >= 2 ? SanctionTemplates.find(messages, args[1]) : null;
        if (template != null) {
            String extra = Utils.joinArgs(args, 2);
            reason = extra.isBlank() ? template.reason() : template.reason() + " - " + extra;
        } else {
            reason = Utils.joinArgs(args, 1);
        }
        String shownReason = messages.reason(reason);

        FileConfiguration config = messages.config();
        int max = Math.max(1, config.getInt("warn.max-active", 3));
        long expireMs = expireMs();

        UUID id = target.getUniqueId();
        String name = target.getName() != null ? target.getName() : args[0];
        String by = sender.getName();

        int active = warns.add(id, shownReason, by, expireMs);
        history.log(id, HistoryStore.Type.WARN, by, shownReason + " (" + active + "/" + max + ")");

        String count = String.valueOf(active);
        String maxText = String.valueOf(max);
        sender.sendMessage(messages.get("warn.warned",
                "player", name, "count", count, "max", maxText, "reason", shownReason));

        Player online = target.getPlayer();
        if (online != null) {
            online.sendMessage(messages.get("warn.you-were-warned",
                    "count", count, "max", maxText, "reason", shownReason));
        }
        StaffAlerts.alert(messages, messages.get("staff.warned",
                "by", by, "player", name, "count", count, "max", maxText, "reason", shownReason), sender);

        // Llegó al límite: muteo automático y las advertencias quedan "usadas"
        if (active >= max) {
            warns.consumeActive(id, expireMs);
            int minutes = Math.max(1, config.getInt("warn.mute-minutes", 60));
            String muteReason = config.getString("warn.mute-reason", "Acumuló demasiadas advertencias");
            autoSanction.muteAutomatically(id, minutes, muteReason, config.getString("auto-sanction.by", "AutoMod"));
            sender.sendMessage(messages.get("warn.limit-reached", "player", name));
        }
        return true;
    }

    private boolean unwarn(CommandSender sender, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.get("warn.unwarn-usage"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            sender.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }

        String name = target.getName() != null ? target.getName() : args[0];
        if (!warns.removeLast(target.getUniqueId(), expireMs())) {
            sender.sendMessage(messages.get("warn.none-active", "player", name));
            return true;
        }
        history.log(target.getUniqueId(), HistoryStore.Type.UNWARN, sender.getName(), "");
        sender.sendMessage(messages.get("warn.unwarned", "player", name));
        return true;
    }

    /** Cuánto dura una advertencia (en milisegundos). 0 o menos = no caducan. */
    private long expireMs() {
        return messages.config().getLong("warn.expire-days", 30L) * 86_400_000L;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean isUnwarn = command.getName().equalsIgnoreCase("unwarn");
        if (args.length == 1) {
            return Utils.match(args[0], Bukkit.getOnlinePlayers().stream().map(Player::getName));
        }
        if (args.length == 2 && !isUnwarn) {
            return Utils.match(args[1], SanctionTemplates.names(messages).stream());
        }
        return List.of();
    }
}