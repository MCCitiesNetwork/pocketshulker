package com.minecraftcitiesnetwork.pocketshulker;

import java.util.UUID;
import org.bukkit.inventory.Inventory;
import org.jetbrains.annotations.NotNull;

/**
 * One open box: the id its tag carries, who opened it, and the view that holds its contents
 * while it is open.
 */
public record Session(@NotNull UUID id, @NotNull UUID player, @NotNull Inventory view) {
}
