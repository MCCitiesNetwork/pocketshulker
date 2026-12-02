package com.minecraftcitiesnetwork.pocketshulker;

import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A copy of an open box's contents, kept in the player's own data.
 *
 * <p>The player's data file holds their inventory too, and both are saved in the same write. So
 * whatever save a crash rolls back to, the empty tagged box in the inventory and the contents
 * here belong to the same moment, and recovery on the next join puts them back together.
 *
 * <p>Each slot is stored under a key of its own, so a change to one slot rewrites one item, not
 * 27. A box of full books is megabytes; rewriting all of it on every click let a client that
 * clicks every tick slow the whole server.
 */
public final class Escrow {

    /** What an escrow holds: the session the box was tagged with, and its slots (null when empty). */
    public record Entry(@NotNull UUID session, @Nullable ItemStack @NotNull [] contents) {
    }

    private final NamespacedKey sessionKey;
    private final NamespacedKey[] slotKeys = new NamespacedKey[BoxItems.SIZE];

    /** Keys {@code escrow_session} and {@code escrow_slot_0} to {@code escrow_slot_26} in the namespace. */
    public Escrow(@NotNull String namespace) {
        this.sessionKey = new NamespacedKey(namespace, "escrow_session");
        for (int i = 0; i < BoxItems.SIZE; i++) {
            this.slotKeys[i] = new NamespacedKey(namespace, "escrow_slot_" + i);
        }
    }

    /** Escrows every slot, for a session that is just starting. */
    public void write(@NotNull Player player, @NotNull UUID session, @Nullable ItemStack @NotNull [] contents) {
        player.getPersistentDataContainer().set(this.sessionKey, PersistentDataType.STRING, session.toString());
        for (int i = 0; i < BoxItems.SIZE; i++) {
            writeSlot(player, i, i < contents.length ? contents[i] : null);
        }
    }

    /** Escrows one slot. */
    public void writeSlot(@NotNull Player player, int slot, @Nullable ItemStack item) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (item == null || item.isEmpty()) {
            data.remove(this.slotKeys[slot]);
        } else {
            data.set(this.slotKeys[slot], PersistentDataType.BYTE_ARRAY, item.serializeAsBytes());
        }
    }

    public @Nullable Entry read(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        String session = data.get(this.sessionKey, PersistentDataType.STRING);
        if (session == null) {
            return null;
        }
        ItemStack[] slots = new ItemStack[BoxItems.SIZE];
        for (int i = 0; i < BoxItems.SIZE; i++) {
            byte[] item = data.get(this.slotKeys[i], PersistentDataType.BYTE_ARRAY);
            slots[i] = item == null ? null : ItemStack.deserializeBytes(item);
        }
        return new Entry(UUID.fromString(session), slots);
    }

    public void clear(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.remove(this.sessionKey);
        for (NamespacedKey key : this.slotKeys) {
            data.remove(key);
        }
    }
}
