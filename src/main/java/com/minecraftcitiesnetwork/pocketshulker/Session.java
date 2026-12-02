package com.minecraftcitiesnetwork.pocketshulker;

import java.util.UUID;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One open box: the id its tag carries, who opened it, the view that holds its contents while it
 * is open, and what was last written to the escrow for each slot, so only slots that changed are
 * written again.
 */
public record Session(@NotNull UUID id, @NotNull UUID player, @NotNull Inventory view,
                      @Nullable ItemStack @NotNull [] escrowed) {

    public Session(@NotNull UUID id, @NotNull UUID player, @NotNull Inventory view) {
        this(id, player, view, new ItemStack[BoxItems.SIZE]);
    }
}
