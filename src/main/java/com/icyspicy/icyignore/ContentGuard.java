package com.icyspicy.icyignore;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.view.AnvilView;

import java.util.ArrayList;
import java.util.List;

/** Vigila lo que se escribe fuera del chat: carteles, libros y nombres en el yunque. */
public final class ContentGuard implements Listener {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final MuteManager mutes;
    private final Messages messages;
    private final ChatFilter filter;

    public ContentGuard(MuteManager mutes, Messages messages, ChatFilter filter) {
        this.mutes = mutes;
        this.messages = messages;
        this.filter = filter;
    }

    /** Carteles: el muteado no puede escribir, y a los demás se les revisan las palabras línea por línea. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Player player = event.getPlayer();
        if (Exemptions.isExempt(player)) {
            return;
        }

        // 1) Muteado: no puede escribir en carteles
        MuteManager.Mute mute = mutes.activeMute(player.getUniqueId());
        if (mute != null) {
            event.setCancelled(true);
            player.sendMessage(messages.get("mute.cannot-write-sign",
                    "time", messages.time(mute.expiresAt()),
                    "reason", messages.reason(mute.reason())));
            return;
        }

        // 2) Palabras prohibidas
        List<Component> lines = event.lines();
        for (int i = 0; i < lines.size(); i++) {
            String text = PLAIN.serialize(lines.get(i));
            if (text.isBlank()) {
                continue;
            }
            ChatFilter.Verdict verdict = filter.inspect(player, text);
            if (verdict.blocked()) {
                event.setCancelled(true);
                player.sendMessage(messages.get(verdict.messageKey()));
                return;
            }
            if (!verdict.text().equals(text)) {
                event.line(i, Component.text(verdict.text()));
            }
        }
    }

    /** Libros: se revisan las páginas y el título. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEditBook(PlayerEditBookEvent event) {
        Player player = event.getPlayer();
        if (Exemptions.isExempt(player)) {
            return;
        }

        BookMeta meta = event.getNewBookMeta();
        boolean changed = false;

        List<Component> pages = meta.pages();
        List<Component> newPages = new ArrayList<>(pages.size());
        for (Component page : pages) {
            String text = PLAIN.serialize(page);
            if (text.isBlank()) {
                newPages.add(page);
                continue;
            }
            ChatFilter.Verdict verdict = filter.inspect(player, text);
            if (verdict.blocked()) {
                event.setCancelled(true);
                player.sendMessage(messages.get(verdict.messageKey()));
                return;
            }
            if (verdict.text().equals(text)) {
                newPages.add(page);
            } else {
                newPages.add(Component.text(verdict.text()));
                changed = true;
            }
        }

        Component newTitle = null;
        Component title = meta.title();
        if (title != null) {
            String text = PLAIN.serialize(title);
            if (!text.isBlank()) {
                ChatFilter.Verdict verdict = filter.inspect(player, text);
                if (verdict.blocked()) {
                    event.setCancelled(true);
                    player.sendMessage(messages.get(verdict.messageKey()));
                    return;
                }
                if (!verdict.text().equals(text)) {
                    newTitle = Component.text(verdict.text());
                }
            }
        }

        if (changed || newTitle != null) {
            if (changed) {
                meta.pages(newPages);
            }
            if (newTitle != null) {
                meta.title(newTitle);
            }
            event.setNewBookMeta(meta);
        }
    }

    /**
     * Yunque: se revisa el nombre justo al sacar el ítem (así no se avisa ni se cuenta
     * una infracción por cada letra que escribe). Con palabras "block" o "censor" no lo deja sacar.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAnvilTake(InventoryClickEvent event) {
        if (event.getRawSlot() != 2 || !(event.getView() instanceof AnvilView view)) {
            return; // no es la casilla de resultado de un yunque
        }
        if (!(event.getWhoClicked() instanceof Player player) || Exemptions.isExempt(player)) {
            return;
        }

        String rename = view.getRenameText();
        if (rename == null || rename.isBlank()) {
            return;
        }
        ChatFilter.Verdict verdict = filter.inspect(player, rename);
        if (verdict.blocked() || !verdict.text().equals(rename)) {
            event.setCancelled(true);
            player.sendMessage(messages.get(verdict.messageKey()));
        }
    }
}