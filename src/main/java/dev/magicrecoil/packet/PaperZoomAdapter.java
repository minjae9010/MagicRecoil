package dev.magicrecoil.packet;

import dev.magicrecoil.aiming.ZoomAdapter;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Sends a player-private FOV adjustment using a copy of the current server abilities. */
public final class PaperZoomAdapter implements ZoomAdapter {
    private static final double MIN_ABSOLUTE_MOVEMENT_RATIO = 0.0001;
    private final Map<UUID, Double> scoped = new HashMap<>();
    private final Method getHandle, getAbilities, getAttribute, send;
    private final Object movementSpeed;
    private final Field connection, walkingSpeed;
    private final Field[] abilityFields;
    private final Constructor<?> newAbilities, newPacket, newAttributePacket, newBundle;

    public static ZoomAdapter create() {
        try {
            Class<?> server = Bukkit.getServer().getClass();
            ClassLoader loader = server.getClassLoader();
            String protocol = "net.minecraft.network.protocol.game.";
            Object movement = loader.loadClass("net.minecraft.world.entity.ai.attributes.Attributes")
                    .getField("MOVEMENT_SPEED").get(null);
            return new PaperZoomAdapter(loader.loadClass(server.getPackageName() + ".entity.CraftPlayer"),
                    loader.loadClass(protocol + "ClientboundPlayerAbilitiesPacket"),
                    loader.loadClass("net.minecraft.network.protocol.Packet"),
                    loader.loadClass("net.minecraft.core.Holder"), movement,
                    loader.loadClass(protocol + "ClientboundUpdateAttributesPacket"),
                    loader.loadClass(protocol + "ClientboundBundlePacket"));
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IllegalStateException("No compatible legacy abilities zoom adapter", error);
        }
    }

    PaperZoomAdapter(Class<?> player, Class<?> packet, Class<?> packetBase, Class<?> holder, Object movementSpeed,
                     Class<?> attributePacket, Class<?> bundle) throws ReflectiveOperationException {
        getHandle = player.getMethod("getHandle");
        Class<?> handle = getHandle.getReturnType();
        connection = handle.getField("connection");
        getAbilities = handle.getMethod("getAbilities");
        getAttribute = handle.getMethod("getAttribute", holder);
        this.movementSpeed = movementSpeed;
        Class<?> abilities = getAbilities.getReturnType();
        newAbilities = abilities.getConstructor();
        walkingSpeed = abilities.getDeclaredField("walkingSpeed");
        walkingSpeed.setAccessible(true);
        if (walkingSpeed.getType() != float.class) throw new NoSuchFieldException("Abilities.walkingSpeed is not float");
        abilityFields = Arrays.stream(abilities.getDeclaredFields()).filter(f -> !Modifier.isStatic(f.getModifiers())).toArray(Field[]::new);
        for (Field field : abilityFields) field.setAccessible(true);
        newPacket = packet.getConstructor(abilities);
        newAttributePacket = attributePacket.getConstructor(int.class, Collection.class);
        newBundle = bundle.getConstructor(Iterable.class);
        send = connection.getType().getMethod("send", packetBase);
    }

    public static float walkingSpeed(double movementAttribute, double factor) {
        if (!Double.isFinite(movementAttribute) || movementAttribute < 0 || !Double.isFinite(factor) || factor < 0.1 || factor > 1) {
            throw new IllegalArgumentException("FOV factor must be in [0.1, 1] and movement speed finite/nonnegative");
        }
        // The client reads the packet field as the denominator of (movement / walkingSpeed + 1) / 2.
        double ratio = 2 * factor - 1;
        // At 2x the exact denominator would be infinite. Use a nearby finite value and retain its sign.
        double absoluteRatio = Math.max(MIN_ABSOLUTE_MOVEMENT_RATIO, Math.abs(ratio));
        double speed = Math.clamp(movementAttribute / absoluteRatio, 0.0001, Float.MAX_VALUE);
        return (float) Math.copySign(speed, ratio);
    }

    @Override public void zoom(Player player, double factor) {
        zoom(player, factor, 1);
    }

    @Override public void zoom(Player player, double factor, double aimMovementMultiplier) {
        requireMainThread();
        var movement = player.getAttribute(Attribute.MOVEMENT_SPEED);
        double speed = movement == null ? 0 : movement.getValue();
        if (speed <= 0 || (factor == 1 && aimMovementMultiplier == 1)) { clear(player); return; }
        // At 1x, cancel only the ADS slowdown in the FOV formula, preserving vanilla movement effects.
        float packetSpeed = factor == 1 ? (float) (player.getWalkSpeed() * 0.5 * aimMovementMultiplier)
                : walkingSpeed(speed, factor);
        UUID id = player.getUniqueId();
        Double previousSpeed = scoped.get(id);
        boolean syncMovement = previousSpeed == null || previousSpeed != speed;
        send(player, packetSpeed, syncMovement);
        if (syncMovement) scoped.put(id, speed);
    }

    @Override public void clear(Player player) {
        requireMainThread();
        if (scoped.remove(player.getUniqueId()) != null) send(player, null, true);
    }

    void send(Player player, Float speed, boolean syncMovement) {
        requireMainThread();
        try {
            Object handle = getHandle.invoke(player);
            Object listener = connection.get(handle);
            if (listener == null) return;
            Object actual = getAbilities.invoke(handle);
            Object copy = newAbilities.newInstance();
            for (Field field : abilityFields) field.set(copy, field.get(actual));
            if (speed != null) walkingSpeed.setFloat(copy, speed);
            Object packet = newPacket.newInstance(copy);
            if (syncMovement) {
                Object movement = getAttribute.invoke(handle, movementSpeed);
                if (movement != null) {
                    // The client applies both packets together before sampling FOV again.
                    Object attributes = newAttributePacket.newInstance(player.getEntityId(), List.of(movement));
                    packet = newBundle.newInstance(List.of(attributes, packet));
                }
            }
            send.invoke(listener, packet);
        } catch (InvocationTargetException error) {
            throw new IllegalStateException("Legacy zoom packet failed", error.getCause());
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Legacy zoom API changed", error);
        }
    }

    private static void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("Zoom requires the server thread");
    }
}
