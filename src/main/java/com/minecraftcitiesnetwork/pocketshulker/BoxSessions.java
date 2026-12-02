package com.minecraftcitiesnetwork.pocketshulker;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Opening a box and putting its contents back.
 *
 * <p>While a box is open, the item is empty and tagged, and its contents exist only in the view
 * (and, as a copy, in the player's escrow). So the item can go anywhere without duplicating
 * anything, and ending a session is the one moment contents move back: exactly once, because the
 * session is taken out of {@link Sessions} first.
 */
public final class BoxSessions {

    private final Sessions sessions;
    private final BoxItems items;
    private final Escrow escrow;
    private final Function<Component, Inventory> views;
    private final Function<UUID, Player> players;
    private final Logger logger;

    public BoxSessions(@NotNull Sessions sessions, @NotNull BoxItems items, @NotNull Escrow escrow,
                       @NotNull Function<Component, Inventory> views, @NotNull Function<UUID, Player> players,
                       @NotNull Logger logger) {
        this.sessions = sessions;
        this.items = items;
        this.escrow = escrow;
        this.views = views;
        this.players = players;
        this.logger = logger;
    }

    /** Opens the box in the given hand; false, with nothing changed, when it cannot be opened. */
    public boolean open(@NotNull Player player, @NotNull EquipmentSlot hand) {
        if (this.sessions.get(player.getUniqueId()) != null || this.escrow.read(player) != null) {
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        ItemStack box = inventory.getItem(hand);
        if (!this.items.isOpenable(box)) {
            return false;
        }

        ItemStack[] contents = BoxItems.contents(box);
        UUID id = UUID.randomUUID();
        BoxItems.setContents(box, new ItemStack[BoxItems.SIZE]);
        this.items.setSessionTag(box, id);
        inventory.setItem(hand, box);
        this.escrow.write(player, id, contents);

        Inventory view = this.views.apply(title(box));
        view.setContents(contents);
        this.sessions.start(new Session(id, player.getUniqueId(), view));

        InventoryView opened = player.openInventory(view);
        if (opened == null || opened.getTopInventory() != view) {
            // Another plugin refused the window: put everything back.
            endOnClose(player, view);
            return false;
        }
        return true;
    }

    private static @NotNull Component title(@NotNull ItemStack box) {
        Component name = box.getData(DataComponentTypes.CUSTOM_NAME);
        return name != null ? name : Component.translatable("container.shulkerBox");
    }

    /** Copies every open view into its player's escrow. Runs every tick. */
    public void syncAll() {
        for (Session session : this.sessions.all()) {
            Player player = this.players.apply(session.player());
            if (player != null) {
                this.escrow.write(player, session.id(), session.view().getContents());
            }
        }
    }

    /** Ends the player's session if {@code closed} is its view. */
    public void endOnClose(@NotNull Player player, @NotNull Inventory closed) {
        Session session = this.sessions.get(player.getUniqueId());
        if (session == null || session.view() != closed) {
            return;
        }
        this.sessions.end(player.getUniqueId());
        restoreToInventory(player, session.id(), session.view().getContents());
    }

    /**
     * Puts the contents into the box tagged with this session, wherever it is in the player's
     * inventory or on their cursor. If it is not there, the contents go into the inventory and
     * what does not fit is dropped at the player's feet. The escrow is cleared last, so a
     * failure part way through leaves it for the next join to recover.
     */
    private void restoreToInventory(@NotNull Player player, @NotNull UUID session,
                                    @Nullable ItemStack @NotNull [] contents) {
        PlayerInventory inventory = player.getInventory();
        boolean placed = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (session.equals(this.items.sessionTag(item))) {
                placed |= release(item, contents, placed);
                inventory.setItem(slot, item);
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (session.equals(this.items.sessionTag(cursor))) {
            placed |= release(cursor, contents, placed);
            player.setItemOnCursor(cursor);
        }
        if (!placed) {
            this.logger.warning(() -> "No box tagged " + session + " in " + player.getName()
                    + "'s inventory; giving them its contents instead.");
            give(player, contents);
        }
        this.escrow.clear(player);
    }

    /** Untags the box, and fills it unless the contents already went elsewhere. True if it took them. */
    private boolean release(@NotNull ItemStack box, @Nullable ItemStack @NotNull [] contents, boolean alreadyPlaced) {
        this.items.clearSessionTag(box);
        if (alreadyPlaced || !BoxItems.isEmpty(box)) {
            return false;
        }
        BoxItems.setContents(box, contents);
        return true;
    }

    private static void give(@NotNull Player player, @Nullable ItemStack @NotNull [] contents) {
        for (ItemStack item : contents) {
            if (item == null) {
                continue;
            }
            Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
            for (ItemStack left : leftover.values()) {
                player.getWorld().dropItem(player.getLocation(), left);
            }
        }
    }
}
