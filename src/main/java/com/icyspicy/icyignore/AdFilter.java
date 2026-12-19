package com.icyspicy.icyignore;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Detecta publicidad (links, dominios e IPs) en un texto. Se arma con los datos del config.yml. */
public final class AdFilter {

    /** found: había publicidad. canCensor: se puede tapar con asteriscos. text: el texto (ya tapado si se pudo). */
    public record Result(boolean found, boolean canCensor, String text) { }

    private static final Pattern IP = Pattern.compile(
            "(?<![\\d.])((?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d))"
                    + "(?::(\\d{1,5}))?(?!\\d|\\.\\d)");

    // "servidor(dot)com", "servidor [punto] com"
    private static final Pattern HIDDEN_DOT = Pattern.compile(
            "\\s*[\\[(]\\s*(?:dot|punto)\\s*[\\])]\\s*", Pattern.CASE_INSENSITIVE);

    private static final String TRAILING = ".,;:!?)]}\"'";

    private final boolean enabled;
    private final boolean censor;
    private final boolean checkIps;
    private final Pattern domains; // null si no se revisan dominios
    private final Set<String> whitelist;

    public AdFilter(FileConfiguration c) {
        this.enabled = c.getBoolean("anti-ads.enabled", true);
        this.censor = "censor".equalsIgnoreCase(c.getString("anti-ads.action", "block"));
        this.checkIps = c.getBoolean("anti-ads.check-ips", true);

        Set<String> allowed = new HashSet<>();
        for (String entry : c.getStringList("anti-ads.whitelist")) {
            String clean = cleanEntry(entry);
            if (!clean.isEmpty()) {
                allowed.add(clean);
            }
        }
        this.whitelist = allowed;

        Pattern domainPattern = null;
        if (c.getBoolean("anti-ads.check-domains", true)) {
            List<String> tlds = new ArrayList<>();
            for (String tld : c.getStringList("anti-ads.tlds")) {
                String clean = tld.trim().toLowerCase(Locale.ROOT).replace(".", "");
                if (clean.matches("[a-z0-9]{2,24}")) {
                    tlds.add(clean);
                }
            }
            if (!tlds.isEmpty()) {
                // (http://)(www.) + nombre.nombre.TERMINACION + (:puerto) + (/ruta)
                domainPattern = Pattern.compile(
                        "(?:https?://)?(?:www\\.)?((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:"
                                + String.join("|", tlds) + "))(?![a-z0-9-])(?::\\d{1,5})?(/\\S*)?",
                        Pattern.CASE_INSENSITIVE);
            }
        }
        this.domains = domainPattern;
    }

    public boolean enabled() {
        return enabled;
    }

    /** true = la publicidad se tapa con asteriscos; false = se bloquea el mensaje. */
    public boolean censors() {
        return censor;
    }

    public Result check(String text) {
        // Sin un punto (o un paréntesis/corchete para el truco "(dot)") no puede haber dominio ni IP
        if (!enabled || (text.indexOf('.') < 0 && text.indexOf('(') < 0 && text.indexOf('[') < 0)) {
            return new Result(false, true, text);
        }

        List<int[]> spans = findBad(text);
        if (!spans.isEmpty()) {
            return new Result(true, true, mask(text, spans));
        }

        // Truco "servidor(dot)com": no se puede tapar con exactitud, solo bloquear
        if (HIDDEN_DOT.matcher(text).find()) {
            String plain = HIDDEN_DOT.matcher(text).replaceAll(".");
            if (!findBad(plain).isEmpty()) {
                return new Result(true, false, text);
            }
        }
        return new Result(false, true, text);
    }

    /** Posiciones [inicio, fin) de la publicidad que NO está en la lista blanca. */
    private List<int[]> findBad(String text) {
        List<int[]> spans = new ArrayList<>();

        if (domains != null) {
            Matcher matcher = domains.matcher(text);
            while (matcher.find()) {
                String domain = matcher.group(1).toLowerCase(Locale.ROOT);
                String path = matcher.group(2);
                int end = matcher.end();
                if (path != null) {
                    String trimmed = trimEnd(path); // quitamos el punto o la coma del final de la frase
                    end -= path.length() - trimmed.length();
                    path = trimmed.length() > 1 ? trimmed.toLowerCase(Locale.ROOT) : null;
                }
                if (!allowedDomain(domain, path)) {
                    spans.add(new int[]{matcher.start(), end});
                }
            }
        }

        if (checkIps) {
            Matcher matcher = IP.matcher(text);
            while (matcher.find()) {
                String ip = matcher.group(1);
                String withPort = matcher.group(2) != null ? ip + ":" + matcher.group(2) : ip;
                if (!whitelist.contains(ip) && !whitelist.contains(withPort)) {
                    spans.add(new int[]{matcher.start(), matcher.end()});
                }
            }
        }

        spans.sort(Comparator.comparingInt(span -> span[0]));
        return spans;
    }

    /** ¿Está permitido este dominio (con su ruta)? Una entrada sin "/" permite todo el dominio y sus subdominios. */
    private boolean allowedDomain(String domain, String path) {
        String full = domain + (path == null ? "" : path);
        for (String allowed : whitelist) {
            if (allowed.indexOf('/') >= 0) {
                // Entrada con ruta (discord.gg/miservidor): solo esa ruta exacta
                if (full.startsWith(allowed)
                        && (full.length() == allowed.length() || "/?#".indexOf(full.charAt(allowed.length())) >= 0)) {
                    return true;
                }
            } else if (domain.equals(allowed) || domain.endsWith("." + allowed)) {
                return true;
            }
        }
        return false;
    }

    private static String mask(String text, List<int[]> spans) {
        StringBuilder out = new StringBuilder(text);
        for (int[] span : spans) {
            for (int i = span[0]; i < span[1]; i++) {
                out.setCharAt(i, '*');
            }
        }
        return out.toString();
    }

    private static String trimEnd(String text) {
        int end = text.length();
        while (end > 0 && TRAILING.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(0, end);
    }

    /** Deja la entrada de la lista blanca en minúsculas y sin "https://", "www." ni "/" final. */
    private static String cleanEntry(String entry) {
        String clean = entry.trim().toLowerCase(Locale.ROOT);
        clean = clean.replaceFirst("^https?://", "").replaceFirst("^www\\.", "");
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }
}