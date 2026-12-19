package com.icyspicy.icyignore;

import org.bukkit.Bukkit;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

public final class Utils {

    /** Lo que se sugiere con Tab al final de /ignore y /mute. */
    public static final List<String> DURATION_SUGGESTIONS = List.of("15", "30", "60", "siempre");

    private static final long MAX_MINUTES = 60L * 24 * 365; // tope: 1 año (para más, usa "siempre")

    private Utils() { }

    /**
     * Lee el tiempo que escribió el jugador: "15", "30m", "2h", "1d" o "siempre".
     * Devuelve los minutos, 0 si es "siempre", o -1 si no se entiende.
     */
    public static long parseMinutes(String text) {
        String t = text.toLowerCase(Locale.ROOT).trim();
        if (t.equals("siempre")) {
            return 0;
        }

        long multiplier = 1; // sin letra, o "m": minutos
        if (t.endsWith("d")) {
            multiplier = 1440;
        } else if (t.endsWith("h")) {
            multiplier = 60;
        }
        if (t.endsWith("d") || t.endsWith("h") || t.endsWith("m")) {
            t = t.substring(0, t.length() - 1);
        }

        try {
            long value = Long.parseLong(t);
            if (value <= 0 || value > MAX_MINUTES / multiplier) {
                return -1;
            }
            return value * multiplier;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Convierte minutos en el momento exacto en que termina (0 = nunca termina). */
    public static long expiresAt(long minutes) {
        return minutes == 0 ? 0 : System.currentTimeMillis() + minutes * 60_000L;
    }

    /** ¿Sigue vigente? (0 significa que no vence nunca). */
    public static boolean isActive(long expiresAt) {
        return expiresAt == 0 || expiresAt > System.currentTimeMillis();
    }

    /** Texto con el tiempo que falta, por ejemplo "1 h 5 min" o la palabra de "siempre". */
    public static String formatRemaining(long expiresAt, String foreverWord) {
        if (expiresAt == 0) {
            return foreverWord;
        }
        long minutes = Math.max(1, (expiresAt - System.currentTimeMillis() + 59_999L) / 60_000L);
        long days = minutes / 1440;
        long hours = (minutes % 1440) / 60;
        long mins = minutes % 60;

        StringBuilder text = new StringBuilder();
        if (days > 0) {
            text.append(days).append(" d ");
        }
        if (hours > 0) {
            text.append(hours).append(" h ");
        }
        if (mins > 0 || text.isEmpty()) {
            text.append(mins).append(" min");
        }
        return text.toString().trim();
    }

    /** Filtra las opciones de Tab según lo que ya escribió el jugador. */
    public static List<String> match(String typed, Stream<String> options) {
        String prefix = typed.toLowerCase(Locale.ROOT);
        return options.filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    /** Nombre de un jugador por su UUID (o el UUID si no se conoce el nombre). */
    public static String nameOf(UUID id) {
        String name = Bukkit.getOfflinePlayer(id).getName();
        return name != null ? name : id.toString();
    }
    /** Une los argumentos desde la posición "start" en un solo texto (para motivos). */
    public static String joinArgs(String[] args, int start) {
        if (args.length <= start) {
            return "";
        }
        return String.join(" ", java.util.Arrays.copyOfRange(args, start, args.length)).trim();
    }
}