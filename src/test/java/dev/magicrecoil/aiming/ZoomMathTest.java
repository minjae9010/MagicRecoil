package dev.magicrecoil.aiming;

import dev.magicrecoil.packet.PaperZoomAdapter;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ZoomMathTest {
    @Test void packetSpeedProducesRequestedVanillaFovFactorWithoutChangingTheMovementAttribute() {
        double[] factors = {0.1, 1.0 / 9.99, 0.125, 0.25, 1.0 / 2.01, 1.0 / 1.99, 0.55, 0.65, 1.0 / 1.35, 0.9, 1};
        for (double speed : new double[]{0.065, 0.1, 0.12}) for (double factor : factors) {
            float packet = PaperZoomAdapter.walkingSpeed(speed, factor);
            assertTrue(Float.isFinite(packet));
            assertEquals(factor > 0.5, packet > 0);
            assertEquals(factor, (speed / packet + 1) / 2, 1e-6);
        }
        assertThrows(IllegalArgumentException.class, () -> PaperZoomAdapter.walkingSpeed(0.1, 0.09));
        assertThrows(IllegalArgumentException.class, () -> PaperZoomAdapter.walkingSpeed(Double.NaN, 0.65));
    }

    @Test void twoTimesUsesAFinitePacketAndNearbyMagnificationsStayOnTheirSide() {
        for (double factor : new double[]{0.499999, 0.5, 0.500001}) {
            float packet = PaperZoomAdapter.walkingSpeed(0.1, factor);
            assertTrue(Float.isFinite(packet));
            assertEquals(factor >= 0.5, packet > 0);
            assertEquals(factor, (0.1 / packet + 1) / 2, 0.000051);
        }
    }
}
