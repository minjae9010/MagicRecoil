package dev.magicrecoil.hit;

import dev.magicrecoil.integration.MovementInput;
import org.bukkit.configuration.ConfigurationSection;

public record BeamSettings(int maxEntitiesHit, String aimSpell, Spread aimed, Spread unaimed, Spread moving,
                           MovementInput movement) {
    public record Spread(float horizontal, float vertical) {}

    public static BeamSettings from(ConfigurationSection config) {
        Object rawLimit = config.get("max-entities-hit", 0);
        if (!(rawLimit instanceof Number limit) || limit.doubleValue() != limit.intValue() || limit.intValue() < 0) {
            throw new IllegalArgumentException("max-entities-hit must be a nonnegative integer");
        }
        var movement = MovementInput.from(config);
        if (!config.contains("beam-spread-by-state")) return new BeamSettings(limit.intValue(), "", null, null, null, movement);
        var spread = config.getConfigurationSection("beam-spread-by-state");
        if (spread == null) throw new IllegalArgumentException("beam-spread-by-state must be a mapping");
        Object aim = spread.get("aim-spell", "");
        if (!(aim instanceof String name)) throw new IllegalArgumentException("beam-spread-by-state.aim-spell must be a spell name");
        Spread aimed = readSpread(spread, "aimed");
        if (aimed != null && name.isBlank()) {
            throw new IllegalArgumentException("beam-spread-by-state.aimed requires aim-spell");
        }
        return new BeamSettings(limit.intValue(), name.trim(), aimed, readSpread(spread, "unaimed"),
                readSpread(spread, "moving"), movement);
    }

    public boolean hasSpread() { return aimed != null || unaimed != null || moving != null; }

    public Spread spread(boolean isAiming, boolean isMoving) {
        if (isMoving && moving != null) return moving;
        return isAiming ? aimed : unaimed;
    }

    private static Spread readSpread(ConfigurationSection config, String key) {
        Object raw = config.get(key);
        if (raw == null) return null;
        String path = "beam-spread-by-state." + key;
        if (raw instanceof ConfigurationSection axes) {
            return new Spread(amount(axes.get("horizontal"), path + ".horizontal"), amount(axes.get("vertical"), path + ".vertical"));
        }
        float amount = amount(raw, path);
        return new Spread(amount, amount);
    }

    private static float amount(Object raw, String path) {
        if (!(raw instanceof Number number) || !Float.isFinite(number.floatValue()) || number.doubleValue() < 0) {
            throw new IllegalArgumentException(path + " must be a finite nonnegative YAML number");
        }
        return number.floatValue();
    }
}
