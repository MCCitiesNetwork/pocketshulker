package com.minecraftcitiesnetwork.pocketshulker;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemContainerContents;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Lockable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Reading and writing what a shulker box item holds, and the tag an open box carries. */
public final class BoxItems {

    /** A shulker box's slot count. */
    public static final int SIZE = 27;

    private final NamespacedKey sessionKey;

    public BoxItems(@NotNull NamespacedKey sessionKey) {
        this.sessionKey = sessionKey;
    }

    public static boolean isBox(@Nullable ItemStack item) {
        return item != null && Tag.SHULKER_BOXES.isTagged(item.getType());
    }

    /**
     * A single box that vanilla would let its holder open: not locked, and with no loot table
     * still to roll. Opening either kind from the hand would bypass what vanilla does with them.
     * Also refused: a box holding items past its 27th slot. The component allows slots up to
     * 255, a command or another plugin can put items there, and the window has nowhere to show
     * them, so opening such a box would lose them.
     */
    public boolean isOpenable(@Nullable ItemStack item) {
        if (!isBox(item) || item.getAmount() != 1 || item.hasData(DataComponentTypes.CONTAINER_LOOT)
                || holdsPastLastSlot(item)) {
            return false;
        }
        // Paper 26.3 has no data component type for minecraft:lock, so it is read off the block state.
        return !(item.getItemMeta() instanceof BlockStateMeta meta
                && meta.getBlockState() instanceof Lockable lockable
                && lockable.isLocked());
    }

    private static boolean holdsPastLastSlot(@NotNull ItemStack box) {
        ItemContainerContents container = box.getData(DataComponentTypes.CONTAINER);
        if (container == null) {
            return false;
        }
        List<ItemStack> items = container.contents();
        for (int i = SIZE; i < items.size(); i++) {
            if (!items.get(i).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** The box's slots, by index; an empty slot is null. */
    public static @Nullable ItemStack @NotNull [] contents(@NotNull ItemStack box) {
        ItemStack[] slots = new ItemStack[SIZE];
        ItemContainerContents container = box.getData(DataComponentTypes.CONTAINER);
        if (container != null) {
            List<ItemStack> items = container.contents();
            for (int i = 0; i < items.size() && i < SIZE; i++) {
                ItemStack item = items.get(i);
                slots[i] = item.isEmpty() ? null : item;
            }
        }
        return slots;
    }

    public static boolean isEmpty(@NotNull ItemStack box) {
        for (ItemStack slot : contents(box)) {
            if (slot != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Replaces the box's contents. An empty box gets the item type's own default back rather
     * than an explicit empty list, so a box that never held anything stays identical to one
     * that was never opened.
     */
    public static void setContents(@NotNull ItemStack box, @Nullable ItemStack @NotNull [] slots) {
        int last = -1;
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && !slots[i].isEmpty()) {
                last = i;
            }
        }
        if (last < 0) {
            box.resetData(DataComponentTypes.CONTAINER);
            return;
        }
        List<ItemStack> list = new ArrayList<>(last + 1);
        for (int i = 0; i <= last; i++) {
            list.add(slots[i] == null || slots[i].isEmpty() ? ItemStack.empty() : slots[i]);
        }
        box.setData(DataComponentTypes.CONTAINER, ItemContainerContents.containerContents(list));
    }

    /**
     * The session an open box belongs to, or null for any other item, including one whose tag is
     * not a session id at all. Never throws: a command or another plugin can put anything under
     * this key, and a restore that threw part way through left the escrow behind to be handed
     * out a second time on the next join.
     */
    public @Nullable UUID sessionTag(@Nullable ItemStack item) {
        if (!isBox(item)) {
            return null;
        }
        PersistentDataContainerView data = item.getPersistentDataContainer();
        if (!data.has(this.sessionKey, PersistentDataType.STRING)) {
            return null;
        }
        try {
            return UUID.fromString(data.get(this.sessionKey, PersistentDataType.STRING));
        } catch (IllegalArgumentException notASessionId) {
            return null;
        }
    }

    public void setSessionTag(@NotNull ItemStack box, @NotNull UUID session) {
        box.editPersistentDataContainer(pdc -> pdc.set(this.sessionKey, PersistentDataType.STRING, session.toString()));
    }

    public void clearSessionTag(@NotNull ItemStack box) {
        box.editPersistentDataContainer(pdc -> pdc.remove(this.sessionKey));
    }
}
