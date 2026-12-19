package com.icyspicy.icyignore;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

public final class MuteSound {

    private MuteSound() { }

    /** Hace sonar el "¡shhh!" (los sonidos salen del config.yml) a los jugadores indicados. */
    public static void play(Messages messages, Player... listeners) {
        FileConfiguration config = messages.config();
        if (!config.getBoolean("mute-sound.enabled", true)) {
            return;
        }

        // Cada línea del config es: sonido;volumen;tono
        for (String line : config.getStringList("mute-sound.sounds")) {
            String[] parts = line.split(";");
            try {
                Key key = Key.key(parts[0].trim());
                float volume = parts.length > 1 ? Float.parseFloat(parts[1].trim()) : 1f;
                float pitch = parts.length > 2 ? Float.parseFloat(parts[2].trim()) : 1f;
                Sound sound = Sound.sound(key, Sound.Source.MASTER, volume, pitch);
                for (Player listener : listeners) {
                    listener.playSound(sound);
                }
            } catch (RuntimeException e) {
                // Línea mal escrita en el config: la saltamos para no romper nada
            }
        }
    }
}
