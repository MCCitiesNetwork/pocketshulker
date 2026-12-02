package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.jetbrains.annotations.NotNull;

/** Turns events into {@link BoxSessions} calls. */
public final class PocketShulkerListener implements Listener {

    /** The permission that lets a player open a box from the hand. */
    static final String USE_PERMISSION = "pocketshulker.use";

    private final Sessions sessions;
    private final BoxSessions boxSessions;

    public PocketShulkerListener(@NotNull Sessions sessions, @NotNull BoxSessions boxSessions) {
        this.sessions = sessions;
        this.boxSessions = boxSessions;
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
            // Only a modified client interacts with a window open; nothing gets used meanwhile.
            event.setCancelled(true);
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
