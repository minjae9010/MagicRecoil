package dev.magicrecoil.aiming;

import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

public interface ScopeOverlay {
    ScopeOverlay NONE = new ScopeOverlay() {
        @Override public void show(Player player, int slot, Key texture) {}
        @Override public void clear(UUID playerId) {}
        @Override public boolean isDisplayItem(ItemStack item) { return false; }
    };

    void show(Player player, int slot, Key texture);
    void clear(UUID playerId);
    boolean isDisplayItem(ItemStack item);
}
