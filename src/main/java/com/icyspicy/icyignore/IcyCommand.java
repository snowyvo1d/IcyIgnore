package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.util.List;
import java.util.stream.Stream;

public final class IcyCommand implements TabExecutor {

    private final Messages messages;
    private final Runnable reloadAction;

    public IcyCommand(Messages messages, Runnable reloadAction) {
        this.messages = messages;
        this.reloadAction = reloadAction;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("icyignore.admin")) {
                sender.sendMessage(messages.get("general.no-permission"));
                return true;
            }
            reloadAction.run();
            sender.sendMessage(messages.get("general.reloaded"));
            return true;
        }

        // "/icy", "/icy ayuda" o cualquier otra cosa: mostramos la ayuda
        sendHelp(sender);
        return true;
    }

    private void sendHelp(CommandSender sender) {
        // Los colores salen del config.yml
        TextColor celeste = messages.color("celeste", NamedTextColor.AQUA);
        TextColor lime = messages.color("lime", TextColor.color(0x7CFF3F));
        TextColor strong = messages.color("purple-strong", TextColor.color(0x9B30FF));
        TextColor light = messages.color("purple-light", TextColor.color(0xCDA4FF));

        // Encabezado: "Icy" en negrita + "spicy" normal + " plugins" en verde lima
        sender.sendMessage(Component.text()
                .append(Component.text("Icy", celeste, TextDecoration.BOLD))
                .append(Component.text("spicy", celeste))
                .append(Component.text(" plugins", lime))
                .build());

        // Comandos para todos los jugadores
        sender.sendMessage(entry("/ignore <jugador> on [tiempo]", "ignore-on", strong, light));
        sender.sendMessage(entry("/ignore <jugador> off", "ignore-off", strong, light));
        sender.sendMessage(entry("/ignore list", "ignore-list", strong, light));
        sender.sendMessage(entry("/report <jugador> <motivo>", "report", strong, light));
        sender.sendMessage(entry("/icy ayuda", "help", strong, light));

        // Líneas solo para quien tenga permiso
        if (sender.hasPermission("icyignore.mute")) {
            sender.sendMessage(entry("/mute <jugador> [plantilla|tiempo] [motivo]", "mute", strong, light));
            sender.sendMessage(entry("/unmute <jugador>", "unmute", strong, light));
            sender.sendMessage(entry("/mute list", "mute-list", strong, light));
            sender.sendMessage(entry("/warn <jugador> [plantilla|motivo]", "warn", strong, light));
            sender.sendMessage(entry("/unwarn <jugador>", "unwarn", strong, light));
        }
        if (sender.hasPermission("icyignore.staff")) {
            sender.sendMessage(entry("/history <jugador>", "history", strong, light));
            sender.sendMessage(entry("/reports", "reports", strong, light));
            sender.sendMessage(entry("/reports ver <id|jugador>", "reports-view", strong, light));
            sender.sendMessage(entry("/reports cerrar <id|jugador> [nota]", "reports-close", strong, light));
            sender.sendMessage(entry("/reports historial <jugador>", "reports-history", strong, light));
        }
        if (sender.hasPermission("icyignore.admin")) {
            sender.sendMessage(entry("/icy reload", "reload", strong, light));
        }

        sender.sendMessage(Component.text(messages.raw("note"), light));
    }

    /** Una línea de ayuda: comando en morado fuerte + explicación en morado claro. */
    private Component entry(String commandText, String helpKey, TextColor strong, TextColor light) {
        return Component.text()
                .append(Component.text(commandText, strong))
                .append(Component.text(" - " + messages.raw(helpKey), light))
                .build();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            Stream<String> options = sender.hasPermission("icyignore.admin")
                    ? Stream.of("ayuda", "reload")
                    : Stream.of("ayuda");
            return Utils.match(args[0], options);
        }
        return List.of();
    }
}