package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Opens shulker boxes from the hand. See docs/superpowers/specs for the design. */
public final class PocketShulkerPlugin extends JavaPlugin {

    /**
     * Where the item tag and the escrow live in persistent data. Fixed, not taken from the
     * plugin's name, because data already written must still be found if the plugin is renamed.
     */
    private static final String NAMESPACE = "pocketshulker";

    private @Nullable BoxSessions boxSessions;

    @Override
    public void onEnable() {
        Sessions sessions = new Sessions();
        BoxItems items = new BoxItems(new NamespacedKey(NAMESPACE, "session"));
        Escrow escrow = new Escrow(NAMESPACE, ItemStack::deserializeBytes, getLogger());
        BoxSessions boxes = new BoxSessions(sessions, items, escrow,
                title -> {
                    BoxView holder = new BoxView();
                    Inventory view = Bukkit.createInventory(holder, InventoryType.SHULKER_BOX, title);
                    holder.bind(view);
                    return view;
                },
                Bukkit::getPlayer,
                player -> nextTick(() -> {
                    if (player.isOnline()) {
                        player.updateInventory();
                    }
                }),
                Bukkit::getCurrentTick, getLogger());
        this.boxSessions = boxes;

        getServer().getPluginManager().registerEvents(new PocketShulkerListener(sessions, items, boxes,
                player -> nextTick(() -> {
                    // Only if nothing else has been opened since: the window is the player's own.
                    if (player instanceof Player online && online.isOnline()
                            && player.getOpenInventory().getType() == InventoryType.CRAFTING) {
                        player.closeInventory();
                    }
                })), this);
        // Every tick, so the escrow is never more than a tick behind the open window.
        getServer().getScheduler().runTaskTimer(this, boxes::syncAll, 1L, 1L);
        // Players already online when the plugin is enabled never fire a join for it.
        getServer().getOnlinePlayers().forEach(boxes::recover);
    }

    @Override
    public void onDisable() {
        if (this.boxSessions != null) {
            this.boxSessions.endAll();
        }
    }

    /**
     * Runs a client correction on the next tick. Not while disabling: the scheduler refuses a
     * disabled plugin's tasks, and the restores {@link #onDisable} makes must not fail over a
     * display fix.
     */
    private void nextTick(@NotNull Runnable task) {
        if (isEnabled()) {
            getServer().getScheduler().runTask(this, task);
        }
    }
}
