package dev.magicrecoil.packet;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/** Sends a private attack-speed snapshot and inventory view to the casting client. */
public final class PaperAttackCooldownPackets {
    private final PaperHotbarPackets hotbar;
    private final Method getAttribute;
    private final Object attackSpeed;
    private final Constructor<?> attributeInstance;
    private final Method setBaseValue;
    private final Constructor<?> attributesPacket;

    public PaperAttackCooldownPackets(PaperHotbarPackets hotbar) throws ReflectiveOperationException {
        this.hotbar = hotbar;
        Class<?> server = Bukkit.getServer().getClass();
        ClassLoader loader = server.getClassLoader();

        String attributes = "net.minecraft.world.entity.ai.attributes.";
        Class<?> holder = loader.loadClass("net.minecraft.core.Holder");
        Class<?> instance = loader.loadClass(attributes + "AttributeInstance");
        getAttribute = hotbar.playerHandle().getMethod("getAttribute", holder);
        attackSpeed = loader.loadClass(attributes + "Attributes").getField("ATTACK_SPEED").get(null);
        attributeInstance = instance.getConstructor(holder, Consumer.class);
        setBaseValue = instance.getMethod("setBaseValue", double.class);
        String protocol = "net.minecraft.network.protocol.game.";
        attributesPacket = loader.loadClass(protocol + "ClientboundUpdateAttributesPacket")
                .getConstructor(int.class, Collection.class);
    }

    public void showSpeed(Player player, double speed) throws ReflectiveOperationException {
        Object snapshot = attributeInstance.newInstance(attackSpeed, (Consumer<Object>) ignored -> {});
        setBaseValue.invoke(snapshot, speed);
        sendSpeed(player, snapshot);
    }

    public void restoreSpeed(Player player) throws ReflectiveOperationException {
        Object actual = getAttribute.invoke(hotbar.handle(player), attackSpeed);
        if (actual != null) sendSpeed(player, actual);
    }

    private void sendSpeed(Player player, Object snapshot) throws ReflectiveOperationException {
        hotbar.send(player, attributesPacket.newInstance(player.getEntityId(), List.of(snapshot)));
    }

    public void showSlot(Player player, int slot, ItemStack item) throws ReflectiveOperationException {
        hotbar.showSlot(player, slot, item);
    }
}
