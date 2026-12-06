package com.minecraftcitiesnetwork.pocketshulker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

/**
 * The order of the steps that open and end a session, with every Bukkit object a mock: what a
 * failure part way through leaves behind. A live server cannot make these steps fail.
 */
class BoxSessionsTest {

    private final Sessions sessions = new Sessions();
    private final BoxItems items = Mockito.mock(BoxItems.class);
    private final Escrow escrow = Mockito.mock(Escrow.class);
    private final Player player = Mockito.mock(Player.class);
    private final PlayerInventory inventory = Mockito.mock(PlayerInventory.class);
    private final Inventory view = Mockito.mock(Inventory.class);
    private final ItemStack box = Mockito.mock(ItemStack.class);
    private final ItemStack original = Mockito.mock(ItemStack.class);
    private final ItemStack diamonds = Mockito.mock(ItemStack.class);
    private final UUID playerId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final ItemStack[] contents = new ItemStack[BoxItems.SIZE];
    @SuppressWarnings("unchecked")
    private final Function<Component, Inventory> views = Mockito.mock(Function.class);
    @SuppressWarnings("unchecked")
    private final Consumer<Player> resyncs = Mockito.mock(Consumer.class);
    private BoxSessions boxSessions;

    @BeforeEach
    void setUp() {
        this.contents[0] = this.diamonds;
        Mockito.when(this.player.getUniqueId()).thenReturn(this.playerId);
        Mockito.when(this.player.getName()).thenReturn("tester");
        Mockito.when(this.player.getInventory()).thenReturn(this.inventory);
        Mockito.when(this.inventory.getSize()).thenReturn(41);
        Mockito.when(this.inventory.addItem(ArgumentMatchers.any())).thenReturn(new HashMap<>());
        Mockito.when(this.view.getContents()).thenReturn(this.contents.clone());
        Mockito.when(this.views.apply(ArgumentMatchers.any())).thenReturn(this.view);
        this.boxSessions = new BoxSessions(this.sessions, this.items, this.escrow, this.views,
                id -> this.player, this.resyncs, () -> 100, Logger.getAnonymousLogger());
    }

    /** The box in slot 0, tagged with the session, empty, as it is while open. */
    private void openBoxInSlotZero() {
        Mockito.when(this.inventory.getItem(0)).thenReturn(this.box);
        Mockito.when(this.items.sessionTag(this.box)).thenReturn(this.sessionId);
        Mockito.when(this.items.isEmpty(this.box)).thenReturn(true);
        Mockito.when(this.box.getAmount()).thenReturn(1);
        this.sessions.start(new Session(this.sessionId, this.playerId, this.view));
    }

    // Ending: the escrow is a second copy of the contents from the moment they are in the box.

    @Test
    void theEscrowIsClearedAsSoonAsTheBoxIsFilledEvenIfALaterStepFails() {
        openBoxInSlotZero();
        // A creative clone of the box, later in the inventory, whose untagging fails.
        ItemStack clone = Mockito.mock(ItemStack.class);
        Mockito.when(this.inventory.getItem(1)).thenReturn(clone);
        Mockito.when(this.items.sessionTag(clone)).thenReturn(this.sessionId);
        Mockito.doThrow(new IllegalStateException("clearSessionTag")).when(this.items).clearSessionTag(clone);

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.endIfOpen(this.player));

        Mockito.verify(this.items).setContents(ArgumentMatchers.eq(this.box), ArgumentMatchers.any());
        Mockito.verify(this.escrow).clear(this.player);
    }

    /** A stack of two copies of the box (made stackable by a plugin) would hold the contents twice. */
    @Test
    void aStackOfBoxesIsNeverFilledAndTheContentsAreGivenLoose() {
        openBoxInSlotZero();
        Mockito.when(this.box.getAmount()).thenReturn(2);

        this.boxSessions.endIfOpen(this.player);

        Mockito.verify(this.items, Mockito.never()).setContents(ArgumentMatchers.any(), ArgumentMatchers.any());
        Mockito.verify(this.items).clearSessionTag(this.box);
        Mockito.verify(this.inventory).addItem(this.diamonds);
        Mockito.verify(this.escrow).clear(this.player);
    }

    /**
     * The box is a live view of its slot, so filling it is enough. Writing it back sends the
     * client the slot at once, outside the server's record of what the client was last sent: a
     * drop handled in the same tick then leaves the client showing a box that is on the ground.
     */
    @Test
    void restoringWritesNothingBackIntoTheSlotOrTheCursor() {
        openBoxInSlotZero();
        Mockito.when(this.player.getItemOnCursor()).thenReturn(this.box);

        this.boxSessions.endIfOpen(this.player);

        Mockito.verify(this.items).setContents(ArgumentMatchers.eq(this.box), ArgumentMatchers.any());
        Mockito.verify(this.inventory, Mockito.never()).setItem(ArgumentMatchers.anyInt(), ArgumentMatchers.any());
        Mockito.verify(this.player, Mockito.never()).setItemOnCursor(ArgumentMatchers.any());
    }

    @Test
    void theEscrowIsKeptIfFillingTheBoxFails() {
        openBoxInSlotZero();
        Mockito.doThrow(new IllegalStateException("setContents")).when(this.items)
                .setContents(ArgumentMatchers.eq(this.box), ArgumentMatchers.any());

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.endIfOpen(this.player));

        Mockito.verify(this.escrow, Mockito.never()).clear(this.player);
    }

    @Test
    void onDeathTheEscrowIsClearedAsSoonAsTheDroppedBoxIsFilled() {
        openBoxInSlotZero();
        ItemStack clone = Mockito.mock(ItemStack.class);
        Mockito.when(this.items.sessionTag(clone)).thenReturn(this.sessionId);
        Mockito.doThrow(new IllegalStateException("clearSessionTag")).when(this.items).clearSessionTag(clone);
        PlayerDeathEvent event = Mockito.mock(PlayerDeathEvent.class);
        Mockito.when(event.getPlayer()).thenReturn(this.player);
        Mockito.when(event.getDrops()).thenReturn(new ArrayList<>(List.of(this.box, clone)));
        Mockito.when(event.getItemsToKeep()).thenReturn(new ArrayList<>());

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.endOnDeath(event));

        Mockito.verify(this.escrow).clear(this.player);
    }

    // Recovery from an escrow whose session id could not be read.

    @Test
    void anEscrowWithNoReadableSessionIsGivenBackLooseAndCleared() {
        Mockito.when(this.escrow.read(this.player)).thenReturn(new Escrow.Entry(null, this.contents));
        Mockito.when(this.inventory.getItem(0)).thenReturn(this.box);

        this.boxSessions.recover(this.player);

        Mockito.verify(this.items, Mockito.never()).setContents(ArgumentMatchers.any(), ArgumentMatchers.any());
        Mockito.verify(this.inventory).addItem(this.diamonds);
        Mockito.verify(this.escrow).clear(this.player);
        Mockito.verify(this.resyncs).accept(this.player);
    }

    /**
     * Every way of putting an item into a player's inventory sends the client the slot at once,
     * outside the server's record of it; a drop in the same tick then left the client showing the
     * dropped item. Resending everything on the next tick corrects it.
     */
    @Test
    void contentsGivenLooseAreResentToTheClientOnTheNextTick() {
        this.sessions.start(new Session(this.sessionId, this.playerId, this.view));

        this.boxSessions.endIfOpen(this.player);

        Mockito.verify(this.inventory).addItem(this.diamonds);
        Mockito.verify(this.resyncs).accept(this.player);
    }

    /** The resend is scheduled, and a disabled plugin cannot schedule: that must not keep the escrow. */
    @Test
    void theEscrowIsClearedBeforeTheResendIsScheduled() {
        this.sessions.start(new Session(this.sessionId, this.playerId, this.view));
        Mockito.doThrow(new IllegalStateException("plugin disabled")).when(this.resyncs).accept(this.player);

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.endIfOpen(this.player));

        Mockito.verify(this.escrow).clear(this.player);
    }

    @Test
    void aFailedOpenClearsTheEscrowBeforeTheResendIsScheduled() {
        boxInHand();
        Mockito.when(this.views.apply(ArgumentMatchers.any())).thenThrow(new IllegalStateException("createInventory"));
        Mockito.doThrow(new IllegalStateException("plugin disabled")).when(this.resyncs).accept(this.player);

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.open(this.player, EquipmentSlot.HAND));

        Mockito.verify(this.escrow).clear(this.player);
    }

    @Test
    void aFilledBoxNeedsNoResend() {
        openBoxInSlotZero();

        this.boxSessions.endIfOpen(this.player);

        Mockito.verify(this.resyncs, Mockito.never()).accept(ArgumentMatchers.any());
    }

    // Opening: all or nothing, from the escrow write to the window.

    private void boxInHand() {
        Mockito.when(this.inventory.getItem(EquipmentSlot.HAND)).thenReturn(this.box);
        Mockito.when(this.items.isOpenable(this.box)).thenReturn(true);
        Mockito.when(this.items.contents(this.box)).thenReturn(this.contents.clone());
        Mockito.when(this.box.clone()).thenReturn(this.original);
    }

    /** As with restoring: the box in the hand is a live view, and a write-back reaches the client untracked. */
    @Test
    void openingEditsTheBoxInPlaceAndWritesNothingBack() {
        boxInHand();
        Mockito.when(this.player.openInventory(this.view)).thenReturn(null);

        this.boxSessions.open(this.player, EquipmentSlot.HAND);

        Mockito.verify(this.items).setSessionTag(ArgumentMatchers.eq(this.box), ArgumentMatchers.any());
        Mockito.verify(this.inventory, Mockito.never()).setItem(EquipmentSlot.HAND, this.box);
    }

    @Test
    void openingIsRefusedWhileAnEscrowIsLeftWithoutReadingIt() {
        boxInHand();
        Mockito.when(this.escrow.has(this.player)).thenReturn(true);

        Assertions.assertFalse(this.boxSessions.open(this.player, EquipmentSlot.HAND));

        Mockito.verify(this.escrow, Mockito.never()).read(this.player);
        Mockito.verify(this.escrow, Mockito.never()).write(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void aFailureMakingTheWindowPutsTheBoxBackAndClearsTheEscrow() {
        boxInHand();
        Mockito.when(this.views.apply(ArgumentMatchers.any())).thenThrow(new IllegalStateException("createInventory"));

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.open(this.player, EquipmentSlot.HAND));

        Mockito.verify(this.inventory).setItem(EquipmentSlot.HAND, this.original);
        Mockito.verify(this.escrow).clear(this.player);
        Mockito.verify(this.resyncs).accept(this.player);
        Assertions.assertNull(this.sessions.get(this.playerId));
    }

    @Test
    void aFailureShowingTheWindowEndsTheSessionEmptiesTheWindowAndPutsTheBoxBack() {
        boxInHand();
        Mockito.when(this.player.openInventory(this.view)).thenThrow(new IllegalStateException("openInventory"));

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.open(this.player, EquipmentSlot.HAND));

        Assertions.assertNull(this.sessions.get(this.playerId));
        Mockito.verify(this.view).clear();
        Mockito.verify(this.inventory).setItem(EquipmentSlot.HAND, this.original);
        Mockito.verify(this.escrow).clear(this.player);
    }

    @Test
    void aFailureAfterTheSessionAlreadyEndedLeavesItsRestoreAlone() {
        boxInHand();
        // A close handler run inside openInventory ends the session, which restores the box; then it throws.
        Mockito.when(this.player.openInventory(this.view)).thenAnswer(call -> {
            this.sessions.end(this.playerId);
            throw new IllegalStateException("openInventory");
        });

        Assertions.assertThrows(IllegalStateException.class, () -> this.boxSessions.open(this.player, EquipmentSlot.HAND));

        Mockito.verify(this.inventory, Mockito.never()).setItem(EquipmentSlot.HAND, this.original);
    }
}
