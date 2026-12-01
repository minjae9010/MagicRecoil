package dev.magicrecoil.packet;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import org.bukkit.Bukkit;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.logging.Level;

/** Keeps viewer-only scope data on matching inventory updates before Minecraft encodes them. */
final class ScopeInventoryPackets {
    private static final int PLAYER_MENU = 0;
    private static final int RAW_INVENTORY = -2;
    private static final int FIRST_MENU_HOTBAR_SLOT = 36;
    private final Field networkConnection, channel;
    private final Constructor<?> inventoryPacket, slotPacket, contentPacket;
    private final Method inventorySlot, inventoryItem;
    private final Method slotMenu, slotIndex, slotState, slotItem;
    private final Method contentMenu, contentState, contentItems, carriedItem, createLegacyList;
    private final Method sameItem, itemCount, copyWithCount;

    ScopeInventoryPackets(ClassLoader loader, Class<?> listener, Constructor<?> inventoryPacket, Class<?> stack)
            throws ReflectiveOperationException {
        networkConnection = listener.getField("connection");
        channel = networkConnection.getType().getField("channel");
        String protocol = "net.minecraft.network.protocol.game.";
        this.inventoryPacket = inventoryPacket;
        Class<?> inventory = inventoryPacket.getDeclaringClass();
        inventorySlot = inventory.getMethod("slot");
        inventoryItem = inventory.getMethod("contents");

        Class<?> slot = loader.loadClass(protocol + "ClientboundContainerSetSlotPacket");
        slotPacket = slot.getConstructor(int.class, int.class, int.class, stack);
        slotMenu = slot.getMethod("getContainerId");
        slotIndex = slot.getMethod("getSlot");
        slotState = slot.getMethod("getStateId");
        slotItem = slot.getMethod("getItem");

        Class<?> content = loader.loadClass(protocol + "ClientboundContainerSetContentPacket");
        boolean record = content.isRecord();
        Class<?> list = record ? List.class : loader.loadClass("net.minecraft.core.NonNullList");
        createLegacyList = record ? null : list.getMethod("createWithCapacity", int.class);
        contentPacket = content.getConstructor(int.class, int.class, list, stack);
        contentMenu = content.getMethod(record ? "containerId" : "getContainerId");
        contentState = content.getMethod(record ? "stateId" : "getStateId");
        contentItems = content.getMethod(record ? "items" : "getItems");
        carriedItem = content.getMethod(record ? "carriedItem" : "getCarriedItem");

        sameItem = stack.getMethod("isSameItemSameComponents", stack, stack);
        itemCount = stack.getMethod("getCount");
        copyWithCount = stack.getMethod("copyWithCount", int.class);
    }

    ScopeWriter attach(Object listener, int hotbarSlot, Object actual, Object decorated) throws ReflectiveOperationException {
        Channel connectionChannel = (Channel) channel.get(networkConnection.get(listener));
        if (connectionChannel == null || !connectionChannel.isActive()) return null;
        ChannelPipeline pipeline = connectionChannel.pipeline();
        ScopeWriter writer = new ScopeWriter(pipeline, hotbarSlot, actual, decorated);
        // Outbound writes reach this after vanilla unpacks bundles and before the packet encoder.
        pipeline.addAfter("encoder", null, writer);
        return writer;
    }

    final class ScopeWriter extends ChannelOutboundHandlerAdapter {
        private final ChannelPipeline pipeline;
        private final int hotbarSlot, playerMenuSlot;
        private final Object actual, decorated;
        private volatile boolean active = true;

        private ScopeWriter(ChannelPipeline pipeline, int hotbarSlot, Object actual, Object decorated) {
            this.pipeline = pipeline;
            this.hotbarSlot = hotbarSlot;
            playerMenuSlot = FIRST_MENU_HOTBAR_SLOT + hotbarSlot;
            this.actual = actual;
            this.decorated = decorated;
        }

        boolean active() { return active; }

        void detach() {
            active = false;
            try { pipeline.remove(this); }
            catch (NoSuchElementException ignored) { /* The connection already removed this handler. */ }
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) throws Exception {
            if (active) {
                try { message = rewrite(message); }
                catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                    active = false;
                    Bukkit.getLogger().log(Level.WARNING, "MagicRecoil could not preserve the scope during inventory sync", error);
                }
            }
            ctx.write(message, promise);
        }

        private Object rewrite(Object packet) throws ReflectiveOperationException {
            if (inventoryPacket.getDeclaringClass().isInstance(packet)) {
                if ((int) inventorySlot.invoke(packet) != hotbarSlot) return packet;
                Object replacement = replacement(inventoryItem.invoke(packet));
                return replacement == null ? packet : inventoryPacket.newInstance(hotbarSlot, replacement);
            }
            if (slotPacket.getDeclaringClass().isInstance(packet)) {
                int menu = (int) slotMenu.invoke(packet);
                int index = (int) slotIndex.invoke(packet);
                if (!(menu == PLAYER_MENU && index == playerMenuSlot || menu == RAW_INVENTORY && index == hotbarSlot)) return packet;
                Object replacement = replacement(slotItem.invoke(packet));
                return replacement == null ? packet : slotPacket.newInstance(menu, slotState.invoke(packet), index, replacement);
            }
            if (contentPacket.getDeclaringClass().isInstance(packet)) {
                int menu = (int) contentMenu.invoke(packet);
                if (menu != PLAYER_MENU) return packet;
                List<?> items = (List<?>) contentItems.invoke(packet);
                if (items.size() <= playerMenuSlot) return packet;
                Object replacement = replacement(items.get(playerMenuSlot));
                if (replacement == null) return packet;
                List<Object> updated = copyContents(items);
                updated.set(playerMenuSlot, replacement);
                return contentPacket.newInstance(menu, contentState.invoke(packet), updated, carriedItem.invoke(packet));
            }
            return packet;
        }

        private Object replacement(Object item) throws ReflectiveOperationException {
            if (!(boolean) sameItem.invoke(null, actual, item)) return null;
            // These private snapshots are read-only on the event loop. Keep the server packet's amount.
            return copyWithCount.invoke(decorated, itemCount.invoke(item));
        }
    }

    @SuppressWarnings("unchecked")
    private List<Object> copyContents(List<?> items) throws ReflectiveOperationException {
        if (createLegacyList == null) return new ArrayList<>(items);
        List<Object> copy = (List<Object>) createLegacyList.invoke(null, items.size());
        copy.addAll(items);
        return copy;
    }
}
