package dev.magicrecoil.packet;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaperZoomAdapterTest {
    public interface FixturePlayer extends Player { Handle getHandle(); }
    public interface PacketBase {}
    public static class Abilities {
        private float walkingSpeed = .1f, flyingSpeed = .05f;
        public boolean flying = true, invulnerable = true, mayfly = true;
    }
    public static class Packet implements PacketBase {
        final Abilities abilities;
        public Packet(Abilities abilities) { this.abilities = abilities; }
    }
    public record AttributePacket(int entityId, Collection<?> attributes) implements PacketBase {}
    public record Bundle(Iterable<PacketBase> packets) implements PacketBase {}
    public static class Holder {}
    private static final Holder MOVEMENT = new Holder();
    public static class Connection {
        PacketBase last;
        int sends;
        public void send(PacketBase packet) { last = packet; sends++; }
    }
    public static class Handle {
        public Connection connection = new Connection();
        final Abilities actual = new Abilities();
        public Abilities getAbilities() { return actual; }
        public Holder getAttribute(Holder attribute) { return attribute; }
    }

    @Test void packetsCopyFlightFlagsWithoutMutatingServerAbilitiesAndRestoreCurrentState() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var player = mock(FixturePlayer.class);
            var handle = new Handle();
            when(player.getHandle()).thenReturn(handle);
            var adapter = adapter();
            adapter.send(player, .3f, false);
            var shown = ((Packet) handle.connection.last).abilities;
            assertEquals(.1f, handle.actual.walkingSpeed);
            assertNotSame(handle.actual, shown);
            assertEquals(.3f, shown.walkingSpeed);
            assertTrue(shown.flying);
            assertTrue(shown.invulnerable);
            assertEquals(.05f, shown.flyingSpeed);
            handle.actual.walkingSpeed = .12f;
            handle.actual.flying = false;
            adapter.send(player, null, true);
            var packets = ((Bundle) handle.connection.last).packets().iterator();
            assertTrue(((AttributePacket) packets.next()).attributes().contains(MOVEMENT));
            var restored = ((Packet) packets.next()).abilities;
            assertEquals(.12f, restored.walkingSpeed);
            assertFalse(restored.flying);
            assertEquals(2, handle.connection.sends);
        }
    }

    @Test void disconnectedPlayersAndAsyncCallsCannotSendPackets() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var player = mock(FixturePlayer.class);
            var handle = new Handle();
            handle.connection = null;
            when(player.getHandle()).thenReturn(handle);
            var adapter = adapter();
            assertDoesNotThrow(() -> adapter.send(player, .2f, false));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            assertThrows(IllegalStateException.class, () -> adapter.send(player, .2f, false));
        }
    }

    private static PaperZoomAdapter adapter() throws ReflectiveOperationException {
        return new PaperZoomAdapter(FixturePlayer.class, Packet.class, PacketBase.class, Holder.class, MOVEMENT,
                AttributePacket.class, Bundle.class);
    }
}
