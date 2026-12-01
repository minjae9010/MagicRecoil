package dev.magicrecoil.packet;

import dev.magicrecoil.aiming.ScopeOverlay;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Sends a private, absolute hotbar slot view and combines the scope with cooldown updates. */
public final class PaperHotbarPackets implements ScopeOverlay {
    private static final NamespacedKey DISPLAY_MARKER = new NamespacedKey("magicrecoil", "scope_view");
    private static final int REFRESH_TICKS = 10;
    private final Method getHandle, send, asNmsCopy;
    private final Field connection;
    private final Constructor<?> inventoryPacket;
    private final Map<UUID, ScopedSlot> scopes = new HashMap<>();

    public PaperHotbarPackets() throws ReflectiveOperationException {
        Class<?> server = Bukkit.getServer().getClass();
        ClassLoader loader = server.getClassLoader();
        String craftPackage = server.getPackageName();
        getHandle = loader.loadClass(craftPackage + ".entity.CraftPlayer").getMethod("getHandle");
        connection = playerHandle().getField("connection");
        send = connection.getType().getMethod("send", loader.loadClass("net.minecraft.network.protocol.Packet"));
        asNmsCopy = loader.loadClass(craftPackage + ".inventory.CraftItemStack").getMethod("asNMSCopy", ItemStack.class);
        inventoryPacket = loader.loadClass("net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket")
                .getConstructor(int.class, asNmsCopy.getReturnType());
    }

    @Override
    public void show(Player player, int slot, Key texture) {
        UUID id = player.getUniqueId();
        ItemStack actual = player.getInventory().getItemInMainHand();
        ScopedSlot current = scopes.get(id);
        try {
            if (current == null || current.slot != slot || !current.texture.equals(texture)) {
                clear(id);
                var scope = new ScopedSlot(slot, texture);
                scopes.put(id, scope);
                present(player, scope, actual);
            } else if (current.visible.getAmount() != actual.getAmount()) {
                present(player, current, actual);
            } else if (Bukkit.getCurrentTick() - current.sentTick >= REFRESH_TICKS) {
                // Reapply after a vanilla or third-party inventory sync.
                sendScope(player, current, current.visible);
            }
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not show the scope overlay", error);
        }
    }

    @Override
    public void clear(UUID playerId) {
        ScopedSlot current = scopes.remove(playerId);
        if (current == null) return;
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return;
        try {
            sendSlot(player, current.slot, player.getInventory().getItem(current.slot));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not clear the scope overlay", error);
        }
    }

    @Override
    public boolean isDisplayItem(ItemStack item) {
        return item != null && !item.isEmpty() && item.getPersistentDataContainer().has(DISPLAY_MARKER, PersistentDataType.BYTE);
    }

    public void showSlot(Player player, int slot, ItemStack item) throws ReflectiveOperationException {
        ScopedSlot scope = scopes.get(player.getUniqueId());
        if (scope != null && scope.slot == slot && item != null && !item.isEmpty()) present(player, scope, item);
        else sendSlot(player, slot, item);
    }

    private void present(Player player, ScopedSlot scope, ItemStack item) throws ReflectiveOperationException {
        ItemStack visible = item.clone();
        visible.editPersistentDataContainer(tags -> tags.set(DISPLAY_MARKER, PersistentDataType.BYTE, (byte) 1));
        visible.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(EquipmentSlot.HAND)
                .cameraOverlay(scope.texture).dispensable(false).swappable(false).damageOnHurt(false));
        sendScope(player, scope, visible);
    }

    private void sendScope(Player player, ScopedSlot scope, ItemStack visible) throws ReflectiveOperationException {
        sendSlot(player, scope.slot, visible);
        scope.visible = visible;
        scope.sentTick = Bukkit.getCurrentTick();
    }

    private void sendSlot(Player player, int slot, ItemStack item) throws ReflectiveOperationException {
        send(player, inventoryPacket.newInstance(slot, asNmsCopy.invoke(null, item)));
    }

    Class<?> playerHandle() { return getHandle.getReturnType(); }
    Object handle(Player player) throws ReflectiveOperationException { return getHandle.invoke(player); }

    void send(Player player, Object packet) throws ReflectiveOperationException {
        Object listener = connection.get(handle(player));
        if (listener != null) send.invoke(listener, packet);
    }

    private static final class ScopedSlot {
        private final int slot;
        private final Key texture;
        private ItemStack visible;
        private int sentTick;

        private ScopedSlot(int slot, Key texture) {
            this.slot = slot;
            this.texture = texture;
        }
    }
}
