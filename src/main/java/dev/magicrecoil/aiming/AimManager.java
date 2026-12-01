package dev.magicrecoil.aiming;

import com.nisovin.magicspells.events.BuffEndEvent;
import com.nisovin.magicspells.events.SpellCastEvent;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** One main-hand weapon per UUID; all access and the single reconciliation task use the server thread. */
public final class AimManager implements Listener {
    private static final NamespacedKey SPEED_KEY = new NamespacedKey("magicrecoil", "aim_speed");
    private final JavaPlugin plugin;
    private final Function<Player, AttributeInstance> movementAttribute;
    private final ZoomAdapter zoom;
    private final ScopeOverlay scope;
    private final SlownessZoom slownessZoom = new SlownessZoom();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private BukkitTask task;

    private static final class Session {
        final String spell;
        final AimSettings settings;
        final int slot;
        final ItemStack item;
        Session(String spell, AimSettings settings, Player player) {
            this.spell = spell;
            this.settings = settings;
            slot = player.getInventory().getHeldItemSlot();
            item = player.getInventory().getItemInMainHand().clone();
        }
        boolean matches(Player player) {
            return slot == player.getInventory().getHeldItemSlot()
                    && item.isSimilar(player.getInventory().getItemInMainHand());
        }
    }

    public AimManager(JavaPlugin plugin) { this(plugin, ZoomAdapter.NONE); }
    public AimManager(JavaPlugin plugin, ZoomAdapter zoom) { this(plugin, zoom, ScopeOverlay.NONE); }
    public AimManager(JavaPlugin plugin, ZoomAdapter zoom, ScopeOverlay scope) {
        this(plugin, player -> player.getAttribute(Attribute.MOVEMENT_SPEED), zoom, scope);
    }
    AimManager(JavaPlugin plugin, Function<Player, AttributeInstance> movementAttribute) {
        this(plugin, movementAttribute, ZoomAdapter.NONE);
    }
    AimManager(JavaPlugin plugin, Function<Player, AttributeInstance> movementAttribute, ZoomAdapter zoom) {
        this(plugin, movementAttribute, zoom, ScopeOverlay.NONE);
    }
    AimManager(JavaPlugin plugin, Function<Player, AttributeInstance> movementAttribute, ZoomAdapter zoom, ScopeOverlay scope) {
        this.plugin = plugin;
        this.movementAttribute = movementAttribute;
        this.zoom = zoom;
        this.scope = scope;
    }

    public boolean cast(Player player, String spell, AimSettings settings) {
        requireMainThread();
        if (!settings.enabled() || !plugin.isEnabled() || !player.isOnline() || player.isDead()) return false;
        spell = spell.toLowerCase(Locale.ROOT);
        Session current = sessions.get(player.getUniqueId());
        if (current != null && current.spell.equals(spell)) {
            if (settings.toggle()) stop(player.getUniqueId());
            return true; // toggle:false is idempotent activation, never mouse hold.
        }
        if (player.getInventory().getItemInMainHand().getType().isAir()) return false;
        stop(player.getUniqueId());
        sessions.put(player.getUniqueId(), new Session(spell, settings, player));
        try {
            reconcile(player, sessions.get(player.getUniqueId()));
            if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
            return true;
        } catch (RuntimeException error) {
            stop(player.getUniqueId());
            throw error;
        }
    }

    public double recoilMultiplier(Player player, String recoilSpell) {
        requireMainThread();
        Session session = sessions.get(player.getUniqueId());
        return session != null && session.matches(player)
                && session.settings.recoilSpells().contains(recoilSpell.toLowerCase(Locale.ROOT))
                ? session.settings.recoilMultiplier() : 1;
    }

    public boolean isAiming(Player player, String aimSpell) {
        requireMainThread();
        Session session = sessions.get(player.getUniqueId());
        return session != null && session.spell.equalsIgnoreCase(aimSpell) && session.matches(player);
    }

    private void tick() {
        for (UUID id : List.copyOf(sessions.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline() || player.isDead()) { stop(id); continue; }
            try { reconcile(player, sessions.get(id)); }
            catch (RuntimeException error) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE, "ADS update failed for " + id, error);
                stop(id);
            }
        }
    }

    private void reconcile(Player player, Session session) {
        var speed = movementAttribute.apply(player);
        if (speed == null) throw new IllegalStateException("Player has no movement speed attribute");
        boolean matches = session.matches(player);
        boolean active = matches && session.settings.movementSpeedMultiplier() != 1;
        var existing = speed.getModifier(SPEED_KEY);
        if (!active) {
            if (existing != null) speed.removeModifier(SPEED_KEY);
        } else if (existing == null) {
            speed.addTransientModifier(new AttributeModifier(SPEED_KEY,
                    session.settings.movementSpeedMultiplier() - 1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
        if (matches && session.settings.zoomEnabled()) {
            if (session.settings.zoomMode() == AimSettings.ZoomMode.SLOWNESS) {
                zoom.clear(player); slownessZoom.zoom(player, session.settings.slownessAmplifier());
            } else {
                slownessZoom.clear(player);
                zoom.zoom(player, session.settings.fovFactor(), session.settings.movementSpeedMultiplier());
            }
        } else { zoom.clear(player); slownessZoom.clear(player); }
        if (matches && session.settings.scopeTexture() != null) scope.show(player, session.slot, session.settings.scopeTexture());
        else scope.clear(player.getUniqueId());
    }

    private void clearEffects(Player player) {
        try {
            var speed = movementAttribute.apply(player);
            if (speed != null && speed.getModifier(SPEED_KEY) != null) speed.removeModifier(SPEED_KEY);
            slownessZoom.clear(player);
        } finally {
            try { zoom.clear(player); }
            finally { scope.clear(player.getUniqueId()); }
        }
    }

    public void stop(UUID id) {
        requireMainThread();
        sessions.remove(id);
        if (sessions.isEmpty() && task != null) { task.cancel(); task = null; }
        Player player = Bukkit.getPlayer(id);
        if (player != null) clearEffects(player);
        else scope.clear(id);
    }

    public void stopSpell(String spell) {
        requireMainThread();
        String normalized = spell.toLowerCase(Locale.ROOT);
        for (UUID id : List.copyOf(sessions.keySet())) if (sessions.get(id).spell.equals(normalized)) stop(id);
    }

    public void clear() {
        requireMainThread();
        for (UUID id : List.copyOf(sessions.keySet())) {
            try { stop(id); }
            catch (RuntimeException error) { plugin.getLogger().log(java.util.logging.Level.SEVERE, "ADS cleanup failed for " + id, error); }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void held(PlayerItemHeldEvent event) {
        Session session = sessions.get(event.getPlayer().getUniqueId());
        if (session == null) return;
        if (session.settings.cancelOnItemSwap()) stop(event.getPlayer().getUniqueId());
        else clearEffects(event.getPlayer()); // before the new slot takes effect; next tick may resume.
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent event) {
        Session session = sessions.get(event.getPlayer().getUniqueId());
        if (session == null) return;
        if (session.settings.cancelOnHandSwap()) stop(event.getPlayer().getUniqueId());
        else clearEffects(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR) public void death(PlayerDeathEvent event) { stop(event.getEntity().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR) public void quit(PlayerQuitEvent event) { stop(event.getPlayer().getUniqueId()); }
    @EventHandler public void join(PlayerJoinEvent event) { clearEffects(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) { stop(event.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) { stop(event.getPlayer().getUniqueId()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) { stop(event.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void gameMode(PlayerGameModeChangeEvent event) { stopScope(event.getPlayer()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void openInventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) stopScope(player);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void clickInventory(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) stopScope(player);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dragInventory(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) stopScope(player);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void creativeInventory(InventoryCreativeEvent event) {
        if (!scope.isDisplayItem(event.getCursor())) return;
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) stopScope(player);
    }

    private void stopScope(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session != null && session.settings.scopeTexture() != null) stop(player.getUniqueId());
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void potion(EntityPotionEffectEvent event) { slownessZoom.changed(event); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void attempting(SpellCastEvent event) {
        if (Bukkit.isPrimaryThread() && event.getCaster() instanceof Player player) stopFor(player, event.getSpell().getInternalName(), false);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void buffEnded(BuffEndEvent event) {
        if (Bukkit.isPrimaryThread() && event.getTarget() instanceof Player player) stopFor(player, event.getBuffSpell().getInternalName(), true);
    }
    private void stopFor(Player player, String spell, boolean buff) {
        Session session = sessions.get(player.getUniqueId());
        if (session != null && (buff ? session.settings.stopOnBuffEnd() : session.settings.stopOnSpells())
                .contains(spell.toLowerCase(Locale.ROOT))) stop(player.getUniqueId());
    }

    private static void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("ADS state requires the server thread");
    }
    public int activePlayers() { return sessions.size(); }
}
