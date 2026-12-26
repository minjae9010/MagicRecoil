package dev.magicrecoil.integration;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

public record MovementInput(boolean sneakAsStationary) {
    public static MovementInput from(ConfigurationSection config) {
        Object value = config.get("sneak-as-stationary", true);
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException("sneak-as-stationary must be true or false");
        }
        return new MovementInput(flag);
    }

    public boolean isMoving(Player player) {
        var input = player.getCurrentInput();
        if (input == null || (sneakAsStationary && input.isSneak())) return false;
        return input.isForward() != input.isBackward() || input.isLeft() != input.isRight();
    }
}
