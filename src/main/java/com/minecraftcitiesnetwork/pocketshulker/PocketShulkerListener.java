package com.minecraftcitiesnetwork.pocketshulker;

import io.papermc.paper.event.player.PlayerPickItemEvent;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Turns events into {@link BoxSessions} calls. */
public final class PocketShulkerListener implements Listener {

    /** The permission that lets a player open a box from the hand. */
    static final String USE_PERMISSION = "pocketshulker.use";

    private final Sessions sessions;
    private final BoxItems items;
    private final BoxSessions boxSessions;

    public PocketShulkerListener(@NotNull Sessions sessions, @NotNull BoxItems items, @NotNull BoxSessions boxSessions) {
        this.sessions = sessions;
        this.items = items;
        this.boxSessions = boxSessions;
    }

    private boolean hasSession(@NotNull HumanEntity player) {
        return this.sessions.get(player.getUniqueId()) != null;
    }

    /**
     * Whether the item is the box this session opened. Not any tagged box: a tag can outlive its
     * session (a box that left by an unlisted path keeps it until it is next opened), and such a
     * box has nothing for the locks to protect.
     */
    private boolean isOpenBox(@NotNull Session session, @Nullable ItemStack item) {
        return session.id().equals(this.items.sessionTag(item));
    }

    /*
     * The locks. None of them is what prevents duplication: the open box is empty, so it can go
     * anywhere. They keep the box where it is, so ordinary play never needs the fallback that
     * returns the contents loose. Each only acts while the player has a box open.
     */

    /** Whether this is a box window that belongs to this player's open session. */
    private boolean isLiveViewOf(@NotNull HumanEntity player, @NotNull Inventory inventory) {
        Session session = this.sessions.get(player.getUniqueId());
        return session != null && session.view() == inventory;
    }

    /**
     * A box window can be opened only by its own session, as it starts: never by another player,
     * and never again once that session has ended.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onOpen(@NotNull InventoryOpenEvent event) {
        Inventory inventory = event.getInventory();
        if (BoxView.isBoxView(inventory) && !isLiveViewOf(event.getPlayer(), inventory)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(@NotNull InventoryClickEvent event) {
        HumanEntity player = event.getWhoClicked();
        Inventory top = event.getView().getTopInventory();
        if (BoxView.isBoxView(top) && !isLiveViewOf(player, top)) {
            // A box window whose session has ended: whatever went in would be lost with it.
            event.setCancelled(true);
            return;
        }
        Session session = this.sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        int hotbar = event.getHotbarButton();
        if (movesBox(event.getClick(),
                isOpenBox(session, event.getCurrentItem()),
                isOpenBox(session, event.getCursor()),
                hotbar >= 0 && isOpenBox(session, player.getInventory().getItem(hotbar)),
                isOpenBox(session, player.getInventory().getItemInOffHand()))) {
            event.setCancelled(true);
        }
    }

    /**
     * Clicks and drags are the only ways a player changes what is in a window, so after either,
     * the escrow is checked against the window on the next tick. Cancelled ones too: checking
     * finds nothing to write, and the cost is one lookup.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void afterClick(@NotNull InventoryClickEvent event) {
        this.boxSessions.markChanged(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterDrag(@NotNull InventoryDragEvent event) {
        this.boxSessions.markChanged(event.getWhoClicked().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(@NotNull InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        Session session = this.sessions.get(event.getWhoClicked().getUniqueId());
        if (BoxView.isBoxView(top) && !isLiveViewOf(event.getWhoClicked(), top)
                || session != null && isOpenBox(session, event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(@NotNull PlayerDropItemEvent event) {
        Session session = this.sessions.get(event.getPlayer().getUniqueId());
        if (session != null && isOpenBox(session, event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHands(@NotNull PlayerSwapHandItemsEvent event) {
        if (hasSession(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHeldItem(@NotNull PlayerItemHeldEvent event) {
        if (hasSession(event.getPlayer())) {
            event.setCancelled(true);
        }
    }



    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(@NotNull PlayerInteractEntityEvent event) {
        if (hasSession(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Has a handler list of its own, so the lock on {@link PlayerInteractEntityEvent} never sees
     * it, and it is the event that moves items onto an armour stand. On 26.3 the server happens
     * to fire it already cancelled after a cancelled interact event; this does not rely on that.
     * Cancelling it also stops the armour stand manipulate event, which comes after it.
     */
    @EventHandler(ignoreCancelled = true)
    public void onInteractAtEntity(@NotNull PlayerInteractAtEntityEvent event) {
        if (hasSession(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /** Pick block and pick entity move hotbar items server-side, through this event alone. */
    @EventHandler(ignoreCancelled = true)
    public void onPickItem(@NotNull PlayerPickItemEvent event) {
        if (hasSession(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    /**
     * Right-clicking air with a box opens it. Not {@code ignoreCancelled}: the server hands
     * right-clicks on air over already cancelled, so the item-use result is what says whether
     * another plugin has vetoed it.
     */
    @EventHandler
    public void onInteract(@NotNull PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (this.sessions.get(player.getUniqueId()) != null) {
            // Only a modified client clicks with a window open; nothing gets used meanwhile. A
            // pressure plate or tripwire the player is carried onto still works: it cannot move
            // the box.
            if (event.getAction() != Action.PHYSICAL) {
                event.setCancelled(true);
            }
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (event.getAction() != Action.RIGHT_CLICK_AIR
                || event.useItemInHand() == Event.Result.DENY
                || hand == null
                || !player.hasPermission(USE_PERMISSION)) {
            return;
        }
        if (this.boxSessions.open(player, hand)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(@NotNull InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            this.boxSessions.endOnClose(player, event.getInventory());
        }
    }

    /**
     * Last, so the box is filled in the drops that will actually fall, and skipped when another
     * plugin cancels the death, so the session simply stays open. A plugin that takes the drops
     * at an earlier priority (a grave, say) takes the empty box, and the contents are dropped
     * beside it rather than lost.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(@NotNull PlayerDeathEvent event) {
        this.boxSessions.endOnDeath(event);
    }

    /** On 26.3 the close event comes first; this is the fallback if it ever does not. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        this.boxSessions.endIfOpen(event.getPlayer());
        this.boxSessions.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onJoin(@NotNull PlayerJoinEvent event) {
        this.boxSessions.recover(event.getPlayer());
    }

    /**
     * Whether a click would move the open box: the clicked item is the box, the cursor holds it,
     * or the click is a number key or off-hand swap reaching the slot the box is in. Moving the
     * box cannot duplicate anything, because it is empty while open; this keeps normal play away
     * from the fallback restore.
     */
    static boolean movesBox(@NotNull ClickType click, boolean currentIsBox, boolean cursorIsBox,
                            boolean hotbarIsBox, boolean offHandIsBox) {
        return currentIsBox
                || cursorIsBox
                || click == ClickType.NUMBER_KEY && hotbarIsBox
                || click == ClickType.SWAP_OFFHAND && offHandIsBox;
    }
}
