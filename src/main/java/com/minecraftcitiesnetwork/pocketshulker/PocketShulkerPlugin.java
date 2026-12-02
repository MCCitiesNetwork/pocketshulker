package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

/** Opens shulker boxes from the hand. See docs/superpowers/specs for the design. */
public final class PocketShulkerPlugin extends JavaPlugin {

    private @Nullable BoxSessions boxSessions;

    @Override
    public void onEnable() {
        Sessions sessions = new Sessions();
        BoxItems items = new BoxItems(new NamespacedKey(this, "session"));
        Escrow escrow = new Escrow(new NamespacedKey(this, "escrow_session"), new NamespacedKey(this, "escrow_items"));
        BoxSessions boxes = new BoxSessions(sessions, items, escrow,
                title -> Bukkit.createInventory(null, InventoryType.SHULKER_BOX, title),
                Bukkit::getPlayer, getLogger());
        this.boxSessions = boxes;

        getServer().getPluginManager().registerEvents(new PocketShulkerListener(sessions, items, boxes), this);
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
}
