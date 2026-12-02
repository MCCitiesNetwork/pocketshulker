package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.jetbrains.annotations.NotNull;

public final class PocketShulkerListener implements Listener {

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
