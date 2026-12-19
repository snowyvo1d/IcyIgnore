package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class HistoryCommand implements TabExecutor {

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private final Messages messages;
    private final HistoryStore history;
    private final MuteManager mutes;
    private final WarnStore warns;
    private final ReportStore reports;
    private final IgnoreManager ignores;

    public HistoryCommand(Messages messages, HistoryStore history, MuteManager mutes,
                          WarnStore warns, ReportStore reports, IgnoreManager ignores) {
        this.messages = messages;
        this.history = history;
        this.mutes = mutes;
        this.warns = warns;
        this.reports = reports;
        this.ignores = ignores;
    }

    private record Line(long time, Component text) { }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(messages.get("history.usage"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            sender.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }
        UUID id = target.getUniqueId();
        String name = target.getName() != null ? target.getName() : args[0];

        // Una sola línea de tiempo con las sanciones y los reportes en su contra
        List<Line> lines = new ArrayList<>();
        for (HistoryStore.Entry entry : history.get(id)) {
            lines.add(new Line(entry.time(), entryLine(entry)));
        }
        String open = messages.config().getString("words.report-open", "abierto");
        String closed = messages.config().getString("words.report-closed", "cerrado");
        for (ReportStore.Report report : reports.allFor(id)) {
            lines.add(new Line(report.time(), messages.get("history.line-report",
                    "date", DATE.format(Instant.ofEpochMilli(report.time())),
                    "by", report.reporterName(),
                    "state", report.open() ? open : closed,
                    "detail", report.reason())));
        }

        if (lines.isEmpty()) {
            sender.sendMessage(messages.get("history.empty", "player", name));
            return true;
        }
        lines.sort(Comparator.comparingLong(Line::time).reversed());
        int max = Math.max(1, messages.config().getInt("history.max-lines", 15));
        int shown = Math.min(max, lines.size());

        sender.sendMessage(messages.get("history.header", "player", name, "count", String.valueOf(shown)));
        sender.sendMessage(statusLine(id));
        for (int i = 0; i < shown; i++) {
            sender.sendMessage(lines.get(i).text());
        }
        return true;
    }

    /** Resumen: muteo actual, advertencias activas, reportes abiertos y cuántos lo bloquearon. */
    private Component statusLine(UUID id) {
        String yes = messages.config().getString("words.yes", "sí");
        String no = messages.config().getString("words.no", "no");

        MuteManager.Mute mute = mutes.activeMute(id);
        String muteText = mute == null ? no : yes + ", " + messages.time(mute.expiresAt());

        long expireMs = messages.config().getLong("warn.expire-days", 30L) * 86_400_000L;
        int max = Math.max(1, messages.config().getInt("warn.max-active", 3));

        return messages.get("history.status",
                "mute", muteText,
                "warns", String.valueOf(warns.activeCount(id, expireMs)),
                "max", String.valueOf(max),
                "reports", String.valueOf(reports.openFor(id).size()),
                "blocks", String.valueOf(ignores.activeBlockers(id).size()));
    }

    private Component entryLine(HistoryStore.Entry entry) {
        String key = switch (entry.type()) {
            case MUTE -> "history.line-mute";
            case UNMUTE -> "history.line-unmute";
            case AUTO_MUTE -> "history.line-automute";
            case WARN -> "history.line-warn";
            case UNWARN -> "history.line-unwarn";
        };
        return messages.get(key,
                "date", DATE.format(Instant.ofEpochMilli(entry.time())),
                "by", entry.by(),
                "detail", entry.detail());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return Utils.match(args[0], Bukkit.getOnlinePlayers().stream().map(Player::getName));
        }
        return List.of();
    }
}