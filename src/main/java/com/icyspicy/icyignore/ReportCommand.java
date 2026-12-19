package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ReportCommand implements TabExecutor {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_REASON_LENGTH = 200;
    private static final int MAX_CONTEXT_CHARS = 100;

    private final Plugin plugin;
    private final Messages messages;
    private final ChatHistory history;
    private final ReportStore store;
    private final File logFile;
    private final Map<UUID, Long> lastReport = new ConcurrentHashMap<>();

    public ReportCommand(Plugin plugin, Messages messages, ChatHistory history, ReportStore store) {
        this.plugin = plugin;
        this.messages = messages;
        this.history = history;
        this.store = store;
        this.logFile = new File(plugin.getDataFolder(), "reports.log");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.get("general.only-players"));
            return true;
        }
        if (args.length < 2) {
            player.sendMessage(messages.get("report.usage"));
            return true;
        }

        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            player.sendMessage(messages.get("general.unknown-player", "player", args[0]));
            return true;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            player.sendMessage(messages.get("report.self"));
            return true;
        }

        long now = System.currentTimeMillis();
        long cooldownMs = messages.config().getLong("report.cooldown-seconds", 60L) * 1000L;
        Long last = lastReport.get(player.getUniqueId());
        if (last != null && now - last < cooldownMs) {
            long secondsLeft = (cooldownMs - (now - last) + 999L) / 1000L;
            player.sendMessage(messages.get("report.cooldown", "seconds", String.valueOf(secondsLeft)));
            return true;
        }
        lastReport.values().removeIf(time -> now - time >= cooldownMs);
        lastReport.put(player.getUniqueId(), now);

        String name = target.getName() != null ? target.getName() : args[0];
        String reason = Utils.joinArgs(args, 1);
        if (reason.length() > MAX_REASON_LENGTH) {
            reason = reason.substring(0, MAX_REASON_LENGTH);
        }

        int contextSize = messages.config().getInt("report.context-messages", 8);
        List<ChatHistory.Entry> context = contextSize > 0
                ? history.recent(target.getUniqueId(), contextSize)
                : List.of();

        // Guardamos el reporte: así el staff lo ve en /reports aunque no esté conectado
        ReportStore.Report report = store.add(player.getUniqueId(), player.getName(),
                target.getUniqueId(), name, reason, context);

        Component hover = messages.get("report.alert-hover");
        if (!context.isEmpty()) {
            hover = hover.append(Component.newline())
                    .append(messages.get("report.context-title", "player", name));
            for (ChatHistory.Entry entry : context) {
                hover = hover.append(Component.newline()).append(contextLine(entry));
            }
        }

        Component alert = messages.get("report.alert",
                        "id", String.valueOf(report.id()),
                        "reporter", player.getName(), "player", name, "reason", reason)
                .clickEvent(ClickEvent.runCommand("/reports ver " + report.id()))
                .hoverEvent(HoverEvent.showText(hover));

        int reached = StaffAlerts.deliver(alert, null);

        Bukkit.getConsoleSender().sendMessage(alert);
        if (!context.isEmpty()) {
            Bukkit.getConsoleSender().sendMessage(messages.get("report.context-title", "player", name));
            for (ChatHistory.Entry entry : context) {
                Bukkit.getConsoleSender().sendMessage(contextLine(entry));
            }
        }

        writeLog(report.id(), player.getName(), name, reason, context);
        player.sendMessage(messages.get(reached > 0 ? "report.sent" : "report.sent-offline"));
        return true;
    }

    private Component contextLine(ChatHistory.Entry entry) {
        return messages.get(entry.cancelled() ? "report.context-line-blocked" : "report.context-line",
                "time", formatTime(entry.time()),
                "message", shorten(entry.text()));
    }

    private static String formatTime(long millis) {
        return TIME_FORMAT.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private static String shorten(String text) {
        String clean = text.replaceAll("[\\r\\n]+", " ");
        return clean.length() > MAX_CONTEXT_CHARS ? clean.substring(0, MAX_CONTEXT_CHARS) + "…" : clean;
    }

    private void writeLog(int id, String reporter, String reported, String reason,
                          List<ChatHistory.Entry> context) {
        String nl = System.lineSeparator();
        StringBuilder text = new StringBuilder();
        text.append(LocalDateTime.now().format(DATE_FORMAT))
                .append(" | #").append(id)
                .append(" | ").append(reporter).append(" -> ").append(reported)
                .append(" | ").append(reason).append(nl);
        for (ChatHistory.Entry entry : context) {
            text.append("    [").append(formatTime(entry.time())).append("] ")
                    .append(shorten(entry.text()))
                    .append(entry.cancelled() ? " (bloqueado)" : "")
                    .append(nl);
        }
        String line = text.toString();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                plugin.getDataFolder().mkdirs();
                Files.writeString(logFile.toPath(), line,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                plugin.getLogger().warning("No se pudo guardar el reporte: " + e.getMessage());
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return Utils.match(args[0], Bukkit.getOnlinePlayers().stream().map(Player::getName));
        }
        return List.of();
    }
}