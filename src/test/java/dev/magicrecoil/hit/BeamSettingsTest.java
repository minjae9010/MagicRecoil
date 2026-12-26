package dev.magicrecoil.hit;

import org.bukkit.configuration.MemoryConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeamSettingsTest {
    @Test void legacyBeamKeepsNativeSpreadAndUnlimitedHits() {
        var settings = BeamSettings.from(new MemoryConfiguration());
        assertEquals(0, settings.maxEntitiesHit());
        assertFalse(settings.hasSpread());
        assertNull(settings.spread(true, true));
    }

    @Test void directionalInputOverridesAimingAndZeroIsAnExplicitOverride() {
        var config = new MemoryConfiguration();
        config.set("max-entities-hit", 2);
        config.set("beam-spread-by-state.aim-spell", " MyGun_Aim ");
        config.set("beam-spread-by-state.aimed", 0);
        config.set("beam-spread-by-state.unaimed", 0.05);
        config.set("beam-spread-by-state.moving.horizontal", 0.15);
        config.set("beam-spread-by-state.moving.vertical", 0.2);
        var settings = BeamSettings.from(config);
        assertEquals(2, settings.maxEntitiesHit());
        assertEquals("MyGun_Aim", settings.aimSpell());
        assertEquals(new BeamSettings.Spread(0, 0), settings.spread(true, false));
        assertEquals(new BeamSettings.Spread(0.05f, 0.05f), settings.spread(false, false));
        assertEquals(new BeamSettings.Spread(0.15f, 0.2f), settings.spread(true, true));
        assertEquals(settings.spread(true, true), settings.spread(false, true));
    }

    @Test void missingMovingSpreadsFallBackToTheAimState() {
        var config = new MemoryConfiguration();
        config.set("beam-spread-by-state.unaimed", 0.1);
        var settings = BeamSettings.from(config);
        assertNull(settings.spread(true, true));
        assertEquals(new BeamSettings.Spread(0.1f, 0.1f), settings.spread(false, true));
    }

    @Test void sneakOverrideIsABooleanOnTheBeamSpell() {
        var config = new MemoryConfiguration();
        config.set("beam-spread-by-state.moving", 0.2);
        assertTrue(BeamSettings.from(config).movement().sneakAsStationary());
        config.set("sneak-as-stationary", false);
        assertFalse(BeamSettings.from(config).movement().sneakAsStationary());
        config.set("sneak-as-stationary", "false");
        assertThrows(IllegalArgumentException.class, () -> BeamSettings.from(config));
    }

    @Test void rejectsInvalidLimitSpreadAndMissingAimReference() {
        var config = new MemoryConfiguration();
        config.set("max-entities-hit", 2.5);
        assertThrows(IllegalArgumentException.class, () -> BeamSettings.from(config));
        config.set("max-entities-hit", 2);
        config.set("beam-spread-by-state.aimed", 0);
        assertThrows(IllegalArgumentException.class, () -> BeamSettings.from(config));
        config.set("beam-spread-by-state.aim-spell", "MyGun_Aim");
        config.set("beam-spread-by-state.moving", Double.POSITIVE_INFINITY);
        assertThrows(IllegalArgumentException.class, () -> BeamSettings.from(config));
    }
}
