package com.minecraftcitiesnetwork.pocketshulker;

import java.util.Base64;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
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

    /**
     * What an escrow holds: the session the box was tagged with (null if it could not be read),
     * and its slots (null when empty or unreadable).
     */
    public record Entry(@Nullable UUID session, @Nullable ItemStack @NotNull [] contents) {
    }

    private final NamespacedKey sessionKey;
    private final NamespacedKey[] slotKeys = new NamespacedKey[BoxItems.SIZE];
    private final Function<byte[], ItemStack> deserializer;
    private final Logger logger;

    /**
     * Keys {@code escrow_session} and {@code escrow_slot_0} to {@code escrow_slot_26} in the
     * namespace. Slots are read back with {@code deserializer}: {@link ItemStack#deserializeBytes}.
     */
    public Escrow(@NotNull String namespace, @NotNull Function<byte[], ItemStack> deserializer, @NotNull Logger logger) {
        this.deserializer = deserializer;
        this.logger = logger;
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

    /** Whether the player has an escrow, whatever its session key holds. Reads no slot. */
    public boolean has(@NotNull Player player) {
        return player.getPersistentDataContainer().has(this.sessionKey);
    }

    /**
     * The player's escrow, or null if they have none. Never throws: another plugin or a data
     * editor can put anything under these keys, and an item can stop being readable after a
     * datapack or version change. A throw here once stopped the player opening any box again.
     * A session id that cannot be read comes back null; a slot that cannot be read comes back
     * empty, and its bytes are logged so an admin can still restore it.
     */
    public @Nullable Entry read(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (!data.has(this.sessionKey)) {
            return null;
        }
        ItemStack[] slots = new ItemStack[BoxItems.SIZE];
        for (int i = 0; i < BoxItems.SIZE; i++) {
            slots[i] = readSlot(player, data, i);
        }
        return new Entry(readSession(player, data), slots);
    }

    private @Nullable UUID readSession(@NotNull Player player, @NotNull PersistentDataContainer data) {
        try {
            return UUID.fromString(data.get(this.sessionKey, PersistentDataType.STRING));
        } catch (RuntimeException unreadable) {
            this.logger.warning(() -> player.getName() + "'s escrow has no readable session id ("
                    + unreadable + "); its contents will be given back loose.");
            return null;
        }
    }

    private @Nullable ItemStack readSlot(@NotNull Player player, @NotNull PersistentDataContainer data, int slot) {
        byte[] bytes;
        try {
            bytes = data.get(this.slotKeys[slot], PersistentDataType.BYTE_ARRAY);
        } catch (RuntimeException wrongType) {
            this.logger.severe(() -> player.getName() + "'s escrow slot " + slot + " is not an item ("
                    + wrongType + "); skipping it.");
            return null;
        }
        if (bytes == null) {
            return null;
        }
        try {
            return this.deserializer.apply(bytes);
        } catch (RuntimeException unreadable) {
            this.logger.severe(() -> player.getName() + "'s escrow slot " + slot + " could not be read ("
                    + unreadable + "); skipping it. Its bytes, base64, for ItemStack.deserializeBytes: "
                    + Base64.getEncoder().encodeToString(bytes));
            return null;
        }
    }

    public void clear(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.remove(this.sessionKey);
        for (NamespacedKey key : this.slotKeys) {
            data.remove(key);
        }
    }
}
