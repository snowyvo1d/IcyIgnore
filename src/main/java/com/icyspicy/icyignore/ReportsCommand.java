package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

public final class ReportsCommand implements TabExecutor, Listener {

    private static final int PAGE_SIZE = 8;
    private static final int HISTORY_LIMIT = 15;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Plugin plugin;
    private final Messages messages;
    private final ReportStore store;

    public ReportsCommand(Plugin plugin, Messages messages, ReportStore store) {
        this.plugin = plugin;
        this.messages = messages;
        this.store = store;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            showList(sender, 1);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "ver" -> show(sender, args);
            case "cerrar" -> close(sender, args);
            case "historial" -> history(sender, args);
            default -> {
                Integer page = parseInt(args[0]);
                if (page != null) {
                    showList(sender, page);
                } else {
                    sender.sendMessage(messages.get("reports.usage"));
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ lista

    private void showList(CommandSender sender, int page) {
        List<ReportStore.Report> open = store.open();
        if (open.isEmpty()) {
            sender.sendMessage(messages.get("reports.none"));
            return;
        }

        // Un renglón por jugador reportado; el que tiene el reporte más reciente va primero
        Map<UUID, List<ReportStore.Report>> groups = new LinkedHashMap<>();
        for (ReportStore.Report report : open) {
            groups.computeIfAbsent(report.targetId(), k -> new ArrayList<>()).add(report);
        }
        List<List<ReportStore.Report>> rows = new ArrayList<>(groups.values());

        int pages = (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int current = Math.max(1, Math.min(page, pages));

        sender.sendMessage(messages.get("reports.list-header", "count", String.valueOf(open.size())));
        int from = (current - 1) * PAGE_SIZE;
        int to = Math.min(rows.size(), current * PAGE_SIZE);
        for (int i = from; i < to; i++) {
            sender.sendMessage(row(rows.get(i)));
        }
        if (pages > 1) {
            sender.sendMessage(pager(current, pages));
        }
    }

    private Component row(List<ReportStore.Report> group) {
        ReportStore.Report latest = group.get(0);
        long people = group.stream().map(ReportStore.Report::reporterId).distinct().count();
        String name = latest.targetName();
        String count = group.size() + (group.size() == 1 ? " reporte" : " reportes")
                + (people > 1 ? " (" + people + " personas)" : "");

        return Component.text()
                .append(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" · " + count + " · ", NamedTextColor.GRAY))
                .append(Component.text(shorten(latest.reason(), 30), NamedTextColor.YELLOW))
                .append(Component.text(" · " + ago(latest.time()) + "  ", NamedTextColor.DARK_GRAY))
                .append(button("[Ver]", NamedTextColor.AQUA, "Ver el detalle",
                        ClickEvent.runCommand("/reports ver " + latest.id())))
                .append(Component.space())
                .append(button("[Mutear]", NamedTextColor.RED, "Preparar el comando /mute",
                        ClickEvent.suggestCommand(muteCommand(name, "10", latest.reason()))))
                .append(Component.space())
                .append(button("[Cerrar]", NamedTextColor.GREEN, "Cerrar todos sus reportes",
                        ClickEvent.runCommand("/reports cerrar " + name)))
                .build();
    }

    private Component pager(int current, int pages) {
        Component previous = current > 1
                ? button("« Anterior", NamedTextColor.AQUA, "Página " + (current - 1),
                ClickEvent.runCommand("/reports " + (current - 1)))
                : Component.text("« Anterior", NamedTextColor.DARK_GRAY);
        Component next = current < pages
                ? button("Siguiente »", NamedTextColor.AQUA, "Página " + (current + 1),
                ClickEvent.runCommand("/reports " + (current + 1)))
                : Component.text("Siguiente »", NamedTextColor.DARK_GRAY);
        return Component.text()
                .append(previous)
                .append(Component.text("   Pág. " + current + "/" + pages + "   ", NamedTextColor.GRAY))
                .append(next)
                .build();
    }

    // ---------------------------------------------------------------- detalle

    private void show(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(messages.get("reports.usage"));
            return;
        }
        UUID target = resolveTarget(args[1]);
        List<ReportStore.Report> all = target != null ? store.allFor(target) : List.of();
        if (all.isEmpty()) {
            sender.sendMessage(messages.get("reports.not-found", "target", args[1]));
            return;
        }
        String name = all.get(0).targetName();
        List<ReportStore.Report> open = store.openFor(target);
        if (open.isEmpty()) {
            sender.sendMessage(messages.get("reports.nothing-open", "player", name));
            return;
        }

        long people = open.stream().map(ReportStore.Report::reporterId).distinct().count();
        sender.sendMessage(Component.text()
                .append(Component.text("Reportes contra ", NamedTextColor.YELLOW))
                .append(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD))
                .append(Component.text(" · " + open.size() + (open.size() == 1 ? " abierto" : " abiertos")
                        + (people > 1 ? " · " + people + " personas distintas" : ""), NamedTextColor.GRAY))
                .build());

        for (ReportStore.Report report : open) {
            sender.sendMessage(Component.text()
                    .append(Component.text("#" + report.id() + " ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(report.reporterName(), NamedTextColor.WHITE))
                    .append(Component.text(" · " + shorten(report.reason(), 60) + " · "
                            + ago(report.time()) + " ", NamedTextColor.GRAY))
                    .append(button("[x]", NamedTextColor.RED, "Cerrar solo este reporte",
                            ClickEvent.runCommand("/reports cerrar " + report.id())))
                    .build());
        }

        // Mensajes recientes del reporte más nuevo que tenga contexto
        open.stream().filter(r -> !r.context().isEmpty()).findFirst().ifPresent(report -> {
            sender.sendMessage(Component.text("Últimos mensajes de " + name
                    + " (reporte #" + report.id() + "):", NamedTextColor.YELLOW));
            for (ChatHistory.Entry entry : report.context()) {
                Component text = Component.text(shorten(entry.text(), 100),
                        entry.cancelled() ? NamedTextColor.RED : NamedTextColor.WHITE);
                sender.sendMessage(Component.text(" [" + formatTime(entry.time()) + "] ", NamedTextColor.DARK_GRAY)
                        .append(text)
                        .append(entry.cancelled()
                                ? Component.text(" (bloqueado)", NamedTextColor.DARK_GRAY)
                                : Component.empty()));
            }
        });

        // Botones: preparan el comando en la barra de chat, el staff solo da Enter
        String reason = open.get(0).reason();
        sender.sendMessage(Component.text()
                .append(button("[Mutear 10 min]", NamedTextColor.RED, "Preparar /mute por 10 minutos",
                        ClickEvent.suggestCommand(muteCommand(name, "10", reason))))
                .append(Component.space())
                .append(button("[Mutear 1 h]", NamedTextColor.RED, "Preparar /mute por 1 hora",
                        ClickEvent.suggestCommand(muteCommand(name, "60", reason))))
                .append(Component.space())
                .append(button("[Mutear siempre]", NamedTextColor.DARK_RED, "Preparar /mute permanente",
                        ClickEvent.suggestCommand(muteCommand(name, "siempre", reason))))
                .append(Component.space())
                .append(button("[Cerrar todos]", NamedTextColor.GREEN, "Cerrar todos sus reportes",
                        ClickEvent.runCommand("/reports cerrar " + name)))
                .build());
    }

    // ----------------------------------------------------------------- cerrar

    private void close(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(messages.get("reports.usage"));
            return;
        }
        String by = sender.getName();
        String note = Utils.joinArgs(args, 2);

        // /reports cerrar <id>
        Integer id = parseInt(args[1]);
        if (id != null && store.get(id) != null) {
            ReportStore.Report report = store.get(id);
            if (store.close(id, by, note)) {
                sender.sendMessage(messages.get("reports.closed-one",
                        "id", String.valueOf(id), "player", report.targetName()));
            } else {
                sender.sendMessage(messages.get("reports.already-closed", "id", String.valueOf(id)));
            }
            return;
        }

        // /reports cerrar <jugador>
        UUID target = resolveTarget(args[1]);
        List<ReportStore.Report> all = target != null ? store.allFor(target) : List.of();
        if (all.isEmpty()) {
            sender.sendMessage(messages.get("reports.not-found", "target", args[1]));
            return;
        }
        String name = all.get(0).targetName();
        int closed = store.closeAllFor(target, by, note);
        if (closed == 0) {
            sender.sendMessage(messages.get("reports.nothing-open", "player", name));
        } else {
            sender.sendMessage(messages.get("reports.closed-many",
                    "count", String.valueOf(closed), "player", name));
        }
    }

    // --------------------------------------------------------------- historial

    private void history(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(messages.get("reports.usage"));
            return;
        }
        UUID target = resolveTarget(args[1]);
        List<ReportStore.Report> all = target != null ? store.allFor(target) : List.of();
        if (all.isEmpty()) {
            sender.sendMessage(messages.get("reports.not-found", "target", args[1]));
            return;
        }
        sender.sendMessage(messages.get("reports.history-header", "player", all.get(0).targetName()));
        for (ReportStore.Report report : all.stream().limit(HISTORY_LIMIT).toList()) {
            Component state = report.open()
                    ? Component.text("abierto", NamedTextColor.YELLOW)
                    : Component.text("cerrado por " + report.closedBy(), NamedTextColor.GREEN);
            sender.sendMessage(Component.text()
                    .append(Component.text("#" + report.id() + " ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(report.reporterName(), NamedTextColor.WHITE))
                    .append(Component.text(" · " + shorten(report.reason(), 50) + " · "
                            + ago(report.time()) + " · ", NamedTextColor.GRAY))
                    .append(state)
                    .build());
        }
    }

    // ------------------------------------------------------ aviso al conectarse

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!messages.config().getBoolean("report.notify-on-join", true)) {
            return;
        }
        Player player = event.getPlayer();
        if (!player.hasPermission("icyignore.staff")) {
            return;
        }
        // Esperamos 2 segundos para que el aviso no quede enterrado entre los mensajes de entrada
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }
            int count = store.openCount();
            if (count == 0) {
                return;
            }
            player.sendMessage(messages.get("reports.join-notice", "count", String.valueOf(count))
                    .clickEvent(ClickEvent.runCommand("/reports"))
                    .hoverEvent(HoverEvent.showText(messages.get("reports.join-hover"))));
        }, 40L);
    }

    // ------------------------------------------------------------------- tab

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return Utils.match(args[0], Stream.of("ver", "cerrar", "historial"));
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("ver") || sub.equals("cerrar")) {
                return Utils.match(args[1], store.open().stream()
                        .map(ReportStore.Report::targetName).distinct());
            }
            if (sub.equals("historial")) {
                return Utils.match(args[1], Stream.concat(
                        Bukkit.getOnlinePlayers().stream().map(Player::getName),
                        store.open().stream().map(ReportStore.Report::targetName)).distinct());
            }
        }
        return List.of();
    }

    // ---------------------------------------------------------------- ayudas

    /** Acepta un id de reporte o el nombre de un jugador y devuelve el UUID del reportado. */
    private UUID resolveTarget(String arg) {
        Integer id = parseInt(arg);
        if (id != null) {
            ReportStore.Report report = store.get(id);
            if (report != null) {
                return report.targetId();
            }
        }
        UUID byName = store.findTargetByName(arg);
        if (byName != null) {
            return byName;
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(arg);
        return cached != null ? cached.getUniqueId() : null;
    }

    private static String muteCommand(String name, String time, String reason) {
        return "/mute " + name + " " + time + " " + reason;
    }

    private static Component button(String label, NamedTextColor color, String hover, ClickEvent click) {
        return Component.text(label, color)
                .clickEvent(click)
                .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY)));
    }

    private static Integer parseInt(String text) {
        try {
            return Integer.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String shorten(String text, int max) {
        String clean = text.replaceAll("[\\r\\n]+", " ");
        return clean.length() > max ? clean.substring(0, max) + "…" : clean;
    }

    private static String formatTime(long millis) {
        return TIME_FORMAT.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private static String ago(long time) {
        long minutes = Math.max(0, (System.currentTimeMillis() - time) / 60_000L);
        if (minutes < 1) {
            return "ahora";
        }
        if (minutes < 60) {
            return "hace " + minutes + " min";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return "hace " + hours + " h";
        }
        return "hace " + hours / 24 + " d";
    }
}