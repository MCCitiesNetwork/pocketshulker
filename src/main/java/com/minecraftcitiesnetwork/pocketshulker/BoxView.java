package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Marks an inventory as an open box's window, so it is recognised even after its session ends.
 * A window can outlive its session (a death another plugin cancels leaves it on screen), and
 * protection that only follows the session would leave such a window unguarded.
 */
public final class BoxView implements InventoryHolder {

    private @Nullable Inventory inventory;

    /** Links the holder to the inventory created with it; called once, straight after creation. */
    void bind(@NotNull Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        if (this.inventory == null) {
            throw new IllegalStateException("BoxView used before its inventory was bound");
        }
        return this.inventory;
    }

    public static boolean isBoxView(@NotNull Inventory inventory) {
        return inventory.getHolder(false) instanceof BoxView;
    }
}
