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
 */
public final class Escrow {

    /** What an escrow holds: the session the box was tagged with, and its slots (null when empty). */
    public record Entry(@NotNull UUID session, @Nullable ItemStack @NotNull [] contents) {
    }

    private final NamespacedKey sessionKey;
    private final NamespacedKey itemsKey;

    public Escrow(@NotNull NamespacedKey sessionKey, @NotNull NamespacedKey itemsKey) {
        this.sessionKey = sessionKey;
        this.itemsKey = itemsKey;
    }

    public void write(@NotNull Player player, @NotNull UUID session, @Nullable ItemStack @NotNull [] contents) {
        ItemStack[] slots = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            slots[i] = contents[i] == null ? ItemStack.empty() : contents[i];
        }
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.set(this.sessionKey, PersistentDataType.STRING, session.toString());
        data.set(this.itemsKey, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(slots));
    }

    public @Nullable Entry read(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        String session = data.get(this.sessionKey, PersistentDataType.STRING);
        byte[] items = data.get(this.itemsKey, PersistentDataType.BYTE_ARRAY);
        if (session == null || items == null) {
            return null;
        }
        ItemStack[] slots = ItemStack.deserializeItemsFromBytes(items);
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && slots[i].isEmpty()) {
                slots[i] = null;
            }
        }
        return new Entry(UUID.fromString(session), slots);
    }

    public void clear(@NotNull Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.remove(this.sessionKey);
        data.remove(this.itemsKey);
    }
}
