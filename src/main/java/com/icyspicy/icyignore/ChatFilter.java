package com.icyspicy.icyignore;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class ChatFilter implements Listener {

    /** Resultado de revisar un texto fuera del chat: si hay que bloquearlo (y con qué mensaje), o el texto ya censurado. */
    public record Verdict(boolean blocked, String text, String messageKey) { }

    /** Acciones de menos a más fuertes: el orden importa (se compara con compareTo). */
    private enum Action {
        ALLOW, CENSOR, BLOCK;

        static Action parse(String text) {
            if (text == null) {
                return BLOCK;
            }
            return switch (text.trim().toLowerCase(Locale.ROOT)) {
                case "allow" -> ALLOW;
                case "censor" -> CENSOR;
                default -> BLOCK; // "block" y cualquier error de escritura
            };
        }
    }

    private record Level(String name, Action action, Pattern pattern) { }

    private record Settings(boolean filterOn, List<Level> levels, Set<String> whitelist, AdFilter ads,
                            boolean spamOn, long minDelayMs, boolean blockRepeated, long repeatWindowMs,
                            boolean capsOn, int capsMinLetters, int capsMaxPercent) { }

    /** Resultado interno de revisar un texto. blockedBy es null si no se bloqueó, o "blocked-word" / "advertising". */
    private record Scan(String blockedBy, String text, boolean changed) { }

    private static final class ChatState {
        long lastTime;
        String lastText = "";
    }

    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}@$]+");
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");

    private final Messages messages;
    private final AutoSanction autoSanction;
    private final Map<UUID, ChatState> states = new ConcurrentHashMap<>();
    private volatile Settings settings;

    public ChatFilter(Messages messages, AutoSanction autoSanction) {
        this.messages = messages;
        this.autoSanction = autoSanction;
        reload();
    }

    public void reload() {
        FileConfiguration c = messages.config();

        // Lista blanca: se compara tal cual (minúsculas, con tildes), así "cono" no deja pasar "coño"
        Set<String> whitelist = new HashSet<>();
        for (String word : c.getStringList("chat-filter.whitelist")) {
            String clean = word.trim().toLowerCase(Locale.ROOT);
            if (!clean.isEmpty()) {
                whitelist.add(clean);
            }
        }

        List<Level> levels = new ArrayList<>();
        ConfigurationSection section = c.getConfigurationSection("chat-filter.levels");
        if (section != null) {
            for (String name : section.getKeys(false)) {
                Action action = Action.parse(section.getString(name + ".action"));
                Level level = buildLevel(name, action, section.getStringList(name + ".words"));
                if (level != null) {
                    levels.add(level);
                }
            }
        } else {
            // Compatibilidad con la config vieja (chat-filter.words + chat-filter.action)
            Action action = Action.parse(c.getString("chat-filter.action", "block"));
            Level level = buildLevel("legacy", action, c.getStringList("chat-filter.words"));
            if (level != null) {
                levels.add(level);
            }
        }

        this.settings = new Settings(
                c.getBoolean("chat-filter.enabled", true),
                List.copyOf(levels),
                whitelist,
                new AdFilter(c),
                c.getBoolean("anti-spam.enabled", true),
                c.getLong("anti-spam.min-delay-ms", 1200L),
                c.getBoolean("anti-spam.block-repeated", true),
                c.getLong("anti-spam.repeat-window-seconds", 30L) * 1000L,
                c.getBoolean("anti-spam.caps.enabled", true),
                c.getInt("anti-spam.caps.min-letters", 8),
                c.getInt("anti-spam.caps.max-percent", 70));
    }

    /**
     * Revisa un texto que NO viene del chat normal (privados, /me, carteles, libros, yunque).
     * Aplica la publicidad y los niveles de palabras. Si hay que bloquearlo, anota una infracción
     * para la sanción automática. Los operadores y el bypass se saltan esto antes de llamar.
     */
    public Verdict inspect(Player player, String text) {
        Scan scan = scan(text, this.settings);
        if (scan.blockedBy() != null) {
            autoSanction.record(player, scan.blockedBy());
            return new Verdict(true, text, "filter." + scan.blockedBy());
        }
        return new Verdict(false, scan.text(), "filter.blocked-word");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Settings s = this.settings;
        if (!(s.filterOn() || s.ads().enabled() || s.spamOn() || s.capsOn())) {
            return;
        }
        Player player = event.getPlayer();
        if (Exemptions.isExempt(player)) {
            return;
        }

        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        String sameText = text.trim().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        ChatState state = states.computeIfAbsent(player.getUniqueId(), k -> new ChatState());

        if (s.spamOn()) {
            long wait = state.lastTime + s.minDelayMs() - now;
            if (wait > 0L) {
                block(event, "filter.too-fast", "too-fast",
                        "seconds", String.format(Locale.ROOT, "%.1f", wait / 1000.0));
                return;
            }
            if (s.blockRepeated() && sameText.equals(state.lastText) && now - state.lastTime < s.repeatWindowMs()) {
                block(event, "filter.repeated", "repeated");
                return;
            }
        }

        boolean changed = false;

        Scan scan = scan(text, s);
        if (scan.blockedBy() != null) {
            block(event, "filter." + scan.blockedBy(), scan.blockedBy());
            return;
        }
        if (scan.changed()) {
            text = scan.text();
            changed = true;
        }

        if (s.capsOn()) {
            long letters = text.chars().filter(Character::isLetter).count();
            if (letters >= s.capsMinLetters()) {
                long upper = text.chars().filter(Character::isUpperCase).count();
                if (upper * 100L / letters > s.capsMaxPercent()) {
                    text = text.toLowerCase(Locale.ROOT);
                    changed = true;
                }
            }
        }

        if (changed) {
            event.message(Component.text(text));
        }
        state.lastTime = now;
        state.lastText = sameText;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        states.remove(event.getPlayer().getUniqueId());
    }

    /** Cancela el mensaje, avisa al jugador y anota la infracción (blocked-word, advertising, repeated o too-fast). */
    private void block(AsyncChatEvent event, String messageKey, String infraction, String... vars) {
        event.setCancelled(true);
        Player player = event.getPlayer();
        player.sendMessage(messages.get(messageKey, vars));
        autoSanction.record(player, infraction);
    }

    // ---------------------------------------------------------------- revisión

    /** Revisa un texto: primero la publicidad y luego las palabras. Lo bloquea, lo censura o lo deja igual. */
    private static Scan scan(String text, Settings s) {
        String current = text;
        boolean changed = false;

        // 1) Publicidad (links, dominios e IPs)
        AdFilter.Result ad = s.ads().check(current);
        if (ad.found()) {
            if (!s.ads().censors() || !ad.canCensor()) {
                return new Scan("advertising", text, false);
            }
            current = ad.text();
            changed = true;
        }

        // 2) Palabras prohibidas
        if (s.filterOn() && !s.levels().isEmpty()) {
            Matcher matcher = TOKEN.matcher(current);
            StringBuilder censored = new StringBuilder();
            boolean anyCensored = false;
            while (matcher.find()) {
                String token = matcher.group();
                Action action = actionFor(token, s);
                if (action == Action.BLOCK) {
                    return new Scan("blocked-word", text, false);
                }
                String replacement = token;
                if (action == Action.CENSOR) {
                    replacement = "*".repeat(token.length());
                    anyCensored = true;
                }
                matcher.appendReplacement(censored, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(censored);
            if (anyCensored) {
                current = censored.toString();
                changed = true;
            }
        }
        return new Scan(null, current, changed);
    }

    /** Acción más fuerte que corresponde a una palabra suelta del mensaje. */
    private static Action actionFor(String token, Settings s) {
        if (s.whitelist().contains(token.toLowerCase(Locale.ROOT))) {
            return Action.ALLOW;
        }
        String normalized = normalize(token);
        Action result = Action.ALLOW;
        for (Level level : s.levels()) {
            if (level.action().compareTo(result) > 0 && level.pattern().matcher(normalized).matches()) {
                result = level.action();
            }
        }
        return result;
    }

    /** Un nivel con todas sus palabras en un solo patrón. "allow" no se compila: no hace nada. */
    private static Level buildLevel(String name, Action action, List<String> words) {
        if (action == Action.ALLOW) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (String word : words) {
            String normalized = normalize(word.trim());
            if (normalized.isBlank()) {
                continue;
            }
            String regex = toRegex(normalized);
            try {
                Pattern.compile(regex);
                parts.add(regex);
            } catch (PatternSyntaxException ignored) {
                // palabra rara que no se puede convertir: la saltamos
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        return new Level(name, action, Pattern.compile("(?:" + String.join("|", parts) + ")"));
    }

    /**
     * Convierte una palabra en un patrón que tolera letras repetidas de más:
     * "idiota" -> i+d+i+o+t+a+ ; "perra" -> p+e+r{2,}a+ (la doble rr se respeta, así no coincide con "pera").
     * Cada grupo de letras iguales es un solo bloque, así el patrón es rápido incluso con textos largos.
     */
    private static String toRegex(String word) {
        StringBuilder regex = new StringBuilder();
        int i = 0;
        while (i < word.length()) {
            char c = word.charAt(i);
            int run = 1;
            while (i + run < word.length() && word.charAt(i + run) == c) {
                run++;
            }
            regex.append(Pattern.quote(String.valueOf(c)));
            regex.append(run == 1 ? "+" : "{" + run + ",}");
            i += run;
        }
        return regex.toString();
    }

    /** Minúsculas, sin tildes y con los reemplazos típicos (1d10t4 -> idiota). NO colapsa letras repetidas. */
    private static String normalize(String input) {
        String lower = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        String clean = ACCENTS.matcher(lower).replaceAll("");
        StringBuilder result = new StringBuilder(clean.length());
        for (char c : clean.toCharArray()) {
            result.append(switch (c) {
                case '0' -> 'o';
                case '1' -> 'i';
                case '3' -> 'e';
                case '4', '@' -> 'a';
                case '5', '$' -> 's';
                case '7' -> 't';
                default -> c;
            });
        }
        return result.toString();
    }
}