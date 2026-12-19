package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class StaffAlerts {

    private static final String PERMISSION = "icyignore.staff";

    private StaffAlerts() { }

    /** Envía el mensaje a los operadores conectados (menos a "except"). Devuelve a cuántos les llegó. */
    public static int deliver(Component message, CommandSender except) {
        int reached = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player != except && player.hasPermission(PERMISSION)) {
                player.sendMessage(message);
                reached++;
            }
        }
        return reached;
    }

    /** Igual que deliver, pero solo si los avisos están activados en el config, y también lo muestra en la consola. */
    public static void alert(Messages messages, Component message, CommandSender except) {
        if (!messages.config().getBoolean("staff-alerts.enabled", true)) {
            return;
        }
        deliver(message, except);
        Bukkit.getConsoleSender().sendMessage(message);
    }
}