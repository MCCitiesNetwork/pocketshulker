package com.minecraftcitiesnetwork.pocketshulker;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Opening a box and putting its contents back.
 *
 * <p>While a box is open, the item is empty and tagged, and its contents exist only in the view
 * (and, as a copy, in the player's escrow). So the item can go anywhere without duplicating
 * anything, and ending a session is the one moment contents move back: exactly once, because the
 * session is taken out of {@link Sessions} first.
 */
public final class BoxSessions {

    private final Sessions sessions;
    private final BoxItems items;
    private final Escrow escrow;
    private final Function<Component, Inventory> views;
    private final Function<UUID, Player> players;
    /** Sends the player's whole inventory again on the next tick: {@code updateInventory()}. */
    private final Consumer<Player> resyncNextTick;
    private final Logger logger;
    /** Players whose open window may have changed since the last sync. */
    private final Set<UUID> changed = new HashSet<>();
    /** The server tick each player last opened a box on. */
    private final Map<UUID, Integer> lastOpened = new HashMap<>();
    private final IntSupplier ticks;

    /** Half a second: slower than no one can reopen a box by hand, fast enough to cap a spammer. */
    static final int OPEN_COOLDOWN_TICKS = 10;

    public BoxSessions(@NotNull Sessions sessions, @NotNull BoxItems items, @NotNull Escrow escrow,
                       @NotNull Function<Component, Inventory> views, @NotNull Function<UUID, Player> players,
                       @NotNull Consumer<Player> resyncNextTick, @NotNull IntSupplier ticks,
                       @NotNull Logger logger) {
        this.sessions = sessions;
        this.items = items;
        this.escrow = escrow;
        this.views = views;
        this.players = players;
        this.resyncNextTick = resyncNextTick;
        this.ticks = ticks;
        this.logger = logger;
    }

    /**
     * Opens the box in the given hand; false, with nothing changed, when it cannot be opened.
     *
     * <p>At most one open per player every {@link #OPEN_COOLDOWN_TICKS}. Opening escrows every
     * slot, which for a box of full books is megabytes of serialising; without a limit, a client
     * opening and closing as fast as it can send packets slowed the whole server.
     */
    public boolean open(@NotNull Player player, @NotNull EquipmentSlot hand) {
        if (this.sessions.get(player.getUniqueId()) != null || this.escrow.has(player)) {
            return false;
        }
        int now = this.ticks.getAsInt();
        Integer last = this.lastOpened.get(player.getUniqueId());
        if (last != null && now - last < OPEN_COOLDOWN_TICKS) {
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        ItemStack box = inventory.getItem(hand);
        if (!this.items.isOpenable(box)) {
            return false;
        }

        ItemStack[] contents = this.items.contents(box);
        UUID id = UUID.randomUUID();
        ItemStack original = box.clone();
        Inventory view = null;
        boolean started = false;
        InventoryView opened;
        try {
            this.escrow.write(player, id, contents);
            // The box is a live view of the hand (asBukkitMirror on 26.3), so these edits are
            // the whole write. Not written back: setItem would send the client the slot outside
            // the server's record of it, and if the window were then refused, the client would
            // be left showing the emptied box after the server had put the full one back.
            this.items.setContents(box, new ItemStack[BoxItems.SIZE]);
            this.items.setSessionTag(box, id);

            view = this.views.apply(this.items.title(box));
            view.setContents(contents);
            Session session = new Session(id, player.getUniqueId(), view);
            System.arraycopy(contents, 0, session.escrowed(), 0, BoxItems.SIZE);
            started = this.sessions.start(session);

            this.lastOpened.put(player.getUniqueId(), now);
            opened = player.openInventory(view);
        } catch (RuntimeException failure) {
            // All or nothing: a half-written escrow with the box still full would be handed out
            // again on the next join, an emptied box with half an escrow would lose the rest, and
            // a session with no window would keep its locks on. Unless something already ended
            // the session (a close handler run by openInventory): that put everything back, and
            // doing it again would hand out a second copy.
            if (!started || this.sessions.end(player.getUniqueId()) != null) {
                if (view != null) {
                    view.clear();
                }
                inventory.setItem(hand, original);
                this.escrow.clear(player);
                this.resyncNextTick.accept(player);
            }
            throw failure;
        }
        if (opened == null || opened.getTopInventory() != view) {
            // Another plugin refused the window: put everything back.
            endOnClose(player, view);
            return false;
        }
        return true;
    }

    /** Forgets a player who left; for the quit event, after their session has ended. */
    public void forget(@NotNull UUID player) {
        this.lastOpened.remove(player);
        this.changed.remove(player);
    }

    /** Notes that the player's open window may have changed; the next {@link #syncAll} checks it. */
    public void markChanged(@NotNull UUID player) {
        if (this.sessions.get(player) != null) {
            this.changed.add(player);
        }
    }

    /**
     * Brings the escrow up to date with every window that may have changed since the last tick,
     * writing only the slots that differ from what was last written. Runs every tick, so the
     * escrow is never more than a tick behind the window.
     */
    public void syncAll() {
        if (this.changed.isEmpty()) {
            return;
        }
        for (UUID playerId : List.copyOf(this.changed)) {
            this.changed.remove(playerId);
            Session session = this.sessions.get(playerId);
            Player player = this.players.apply(playerId);
            if (session == null || player == null) {
                continue;
            }
            ItemStack[] now = session.view().getContents();
            ItemStack[] escrowed = session.escrowed();
            for (int i = 0; i < BoxItems.SIZE; i++) {
                ItemStack item = now[i] == null || now[i].isEmpty() ? null : now[i];
                if (!Objects.equals(item, escrowed[i])) {
                    this.escrow.writeSlot(player, i, item);
                    escrowed[i] = item == null ? null : item.clone();
                }
            }
        }
    }

    /** Ends the player's session if {@code closed} is its view. */
    public void endOnClose(@NotNull Player player, @NotNull Inventory closed) {
        Session session = this.sessions.get(player.getUniqueId());
        if (session == null || session.view() != closed) {
            return;
        }
        endIfOpen(player);
    }

    /** Ends the player's session, whatever its view, putting the contents back into the inventory. */
    public void endIfOpen(@NotNull Player player) {
        Session session = this.sessions.end(player.getUniqueId());
        if (session != null) {
            restoreToInventory(player, session.id(), takeContents(session));
        }
    }

    /**
     * Moves the contents out of the view, leaving it empty. A session can end while its window is
     * still open (a death that another plugin then cancels, for one), and a window that still
     * held the contents would be a second copy of what just went back into the box.
     */
    private static @Nullable ItemStack @NotNull [] takeContents(@NotNull Session session) {
        ItemStack[] contents = session.view().getContents();
        session.view().clear();
        return contents;
    }

    /**
     * Ends the session of a player who died. The server has already copied the drops out of the
     * inventory by now and will clear the inventory after the close event that follows, so the
     * contents have to go into the drops, or into the kept items, here.
     */
    public void endOnDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getPlayer();
        if (event.getKeepInventory()) {
            // The inventory survives the death as it is.
            endIfOpen(player);
            return;
        }
        Session session = this.sessions.end(player.getUniqueId());
        if (session == null) {
            return;
        }
        ItemStack[] contents = takeContents(session);
        boolean placed = false;
        for (List<ItemStack> list : List.of(event.getDrops(), event.getItemsToKeep())) {
            for (ItemStack item : list) {
                if (session.id().equals(this.items.sessionTag(item))) {
                    placed |= release(player, item, contents, placed);
                }
            }
        }
        if (!placed) {
            this.logger.warning(() -> "No box tagged " + session.id() + " in " + player.getName()
                    + "'s death drops; dropping its contents instead.");
            for (ItemStack item : contents) {
                if (item != null) {
                    event.getDrops().add(item);
                }
            }
            this.escrow.clear(player);
        }
    }

    /** Puts back a box whose session never ended, because the server stopped without closing it. */
    public void recover(@NotNull Player player) {
        Escrow.Entry entry = this.escrow.read(player);
        if (entry == null || this.sessions.get(player.getUniqueId()) != null) {
            return;
        }
        this.logger.warning(() -> player.getName() + " had a box open when the server last stopped"
                + " without closing it; putting its contents back.");
        UUID session = entry.session();
        if (session == null) {
            // No box can be matched to it; reading the escrow has already logged why.
            giveLoose(player, entry.contents());
        } else {
            restoreToInventory(player, session, entry.contents());
        }
    }

    /** Ends every session; for plugin disable. */
    public void endAll() {
        for (Session session : this.sessions.all()) {
            Player player = this.players.apply(session.player());
            if (player != null) {
                // Ends the session through the close event, and shuts the window on the client.
                player.closeInventory();
                endIfOpen(player);
            }
        }
    }

    /**
     * Puts the contents into the box tagged with this session, wherever it is in the player's
     * inventory or on their cursor. If it is not there, the contents go into the inventory and
     * what does not fit is dropped at the player's feet.
     *
     * <p>The escrow is cleared the moment the contents are in a box, or once they have all been
     * given: from then on it is a second copy. Before that, a failure leaves it for the next join
     * to recover.
     */
    private void restoreToInventory(@NotNull Player player, @NotNull UUID session,
                                    @Nullable ItemStack @NotNull [] contents) {
        if (!placeInTaggedBox(player, session, contents)) {
            this.logger.warning(() -> "No box tagged " + session + " in " + player.getName()
                    + "'s inventory; giving them its contents instead.");
            giveLoose(player, contents);
        }
    }

    /**
     * Adds the contents to the inventory, dropping what does not fit, then clears the escrow.
     *
     * <p>Every way of putting an item into a player's inventory ({@code addItem}, {@code setItem},
     * {@code setContents}) sends the client the slot at once, outside the server's record of what
     * the client was last sent. A drop handled in the same tick (closing, then Q, quickly) then
     * left the client showing the dropped item. Resending the whole inventory on the next tick
     * corrects it, by which time any such drop has been handled.
     *
     * <p>The escrow is cleared first: scheduling can fail (a plugin that is disabling cannot
     * schedule), and an escrow left behind once the contents are given would be handed out again
     * on the next join.
     */
    private void giveLoose(@NotNull Player player, @Nullable ItemStack @NotNull [] contents) {
        give(player, contents);
        this.escrow.clear(player);
        this.resyncNextTick.accept(player);
    }

    /**
     * Fills the inventory's or cursor's box tagged with this session, and untags them all. True
     * if one took the contents.
     *
     * <p>{@code getItem(int)} and {@code getItemOnCursor()} return live views (on 26.3, checked
     * in the bytecode: {@code CraftItemStack.asBukkitMirror}), so editing the box is the whole
     * write; the server sends the change at the end of the tick like any other. Nothing is
     * written back. {@code PlayerInventory.setItem} would send the client the slot at once,
     * outside the server's record of what the client was last sent, and a drop handled in the
     * same tick (closing, then Q, quickly) left the client showing a box that was on the ground.
     */
    private boolean placeInTaggedBox(@NotNull Player player, @NotNull UUID session,
                                     @Nullable ItemStack @NotNull [] contents) {
        PlayerInventory inventory = player.getInventory();
        boolean placed = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (session.equals(this.items.sessionTag(item))) {
                placed |= release(player, item, contents, placed);
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (session.equals(this.items.sessionTag(cursor))) {
            placed |= release(player, cursor, contents, placed);
        }
        return placed;
    }

    /**
     * Untags the box, and fills it unless the contents already went elsewhere or it is a stack. True if it took
     * them, in which case the escrow is cleared at once: the box is a live view of the slot or
     * drop it sits in, so it already holds the contents, and the escrow is now a second copy.
     */
    private boolean release(@NotNull Player player, @NotNull ItemStack box,
                            @Nullable ItemStack @NotNull [] contents, boolean alreadyPlaced) {
        this.items.clearSessionTag(box);
        // A stack would hold the contents once per box: a box made stackable by a plugin can merge
        // with an exact copy of itself while open. Such a stack gets them loose instead.
        if (alreadyPlaced || box.getAmount() != 1 || !this.items.isEmpty(box)) {
            return false;
        }
        this.items.setContents(box, contents);
        this.escrow.clear(player);
        return true;
    }

    private static void give(@NotNull Player player, @Nullable ItemStack @NotNull [] contents) {
        for (ItemStack item : contents) {
            if (item == null) {
                continue;
            }
            Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
            for (ItemStack left : leftover.values()) {
                player.getWorld().dropItem(player.getLocation(), left);
            }
        }
    }
}
