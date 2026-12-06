package com.minecraftcitiesnetwork.pocketshulker;

import io.papermc.paper.event.player.PlayerPickItemEvent;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

/**
 * The locks, one event at a time, with every Bukkit object a mock. The live tests show each lock
 * holds against a real client; these show each one acts only while a box is open, and only on
 * that box, which a live server reaches only by chance.
 */
class PocketShulkerListenerTest {

    private final Sessions sessions = new Sessions();
    private final BoxItems items = Mockito.mock(BoxItems.class);
    private final BoxSessions boxSessions = Mockito.mock(BoxSessions.class);
    @SuppressWarnings("unchecked")
    private final Consumer<HumanEntity> closes = Mockito.mock(Consumer.class);
    private final PocketShulkerListener listener = new PocketShulkerListener(this.sessions, this.items, this.boxSessions, this.closes);
    private final Player player = Mockito.mock(Player.class);
    private final PlayerInventory inventory = Mockito.mock(PlayerInventory.class);
    private final UUID playerId = UUID.randomUUID();
    private final UUID sessionId = UUID.randomUUID();
    private final Inventory view = boxWindow();
    private final ItemStack openBox = Mockito.mock(ItemStack.class);
    private final ItemStack staleBox = Mockito.mock(ItemStack.class);
    private final ItemStack stone = Mockito.mock(ItemStack.class);

    @BeforeEach
    void setUp() {
        Mockito.when(this.player.getUniqueId()).thenReturn(this.playerId);
        Mockito.when(this.player.getInventory()).thenReturn(this.inventory);
        Mockito.when(this.player.hasPermission(PocketShulkerListener.USE_PERMISSION)).thenReturn(true);
        Mockito.when(this.items.sessionTag(this.openBox)).thenReturn(this.sessionId);
        // A box whose tag outlived its session: a box that left by a path no lock covers.
        Mockito.when(this.items.sessionTag(this.staleBox)).thenReturn(UUID.randomUUID());
    }

    private static Inventory boxWindow() {
        Inventory window = Mockito.mock(Inventory.class);
        Mockito.when(window.getHolder(false)).thenReturn(new BoxView());
        return window;
    }

    private void open() {
        this.sessions.start(new Session(this.sessionId, this.playerId, this.view));
    }

    private <T extends PlayerEvent & Cancellable> T playerEvent(Class<T> type) {
        T event = Mockito.mock(type);
        Mockito.when(event.getPlayer()).thenReturn(this.player);
        return event;
    }

    // Locks that hold everything still while a box is open, and nothing otherwise.

    @Test
    void handSwapHeldSlotEntityUseAndPickAreRefusedOnlyWhileABoxIsOpen() {
        for (boolean isOpen : new boolean[] {false, true}) {
            if (isOpen) {
                open();
            }
            PlayerSwapHandItemsEvent swap = playerEvent(PlayerSwapHandItemsEvent.class);
            PlayerItemHeldEvent held = playerEvent(PlayerItemHeldEvent.class);
            PlayerInteractEntityEvent entity = playerEvent(PlayerInteractEntityEvent.class);
            PlayerInteractAtEntityEvent at = playerEvent(PlayerInteractAtEntityEvent.class);
            PlayerPickItemEvent pick = playerEvent(PlayerPickItemEvent.class);

            this.listener.onSwapHands(swap);
            this.listener.onHeldItem(held);
            this.listener.onInteractEntity(entity);
            this.listener.onInteractAtEntity(at);
            this.listener.onPickItem(pick);

            for (Cancellable event : new Cancellable[] {swap, held, entity, at, pick}) {
                Mockito.verify(event, Mockito.times(isOpen ? 1 : 0)).setCancelled(true);
            }
        }
    }

    // Dropping: only the box this session opened is held back.

    private PlayerDropItemEvent drop(ItemStack stack) {
        PlayerDropItemEvent event = playerEvent(PlayerDropItemEvent.class);
        Item entity = Mockito.mock(Item.class);
        Mockito.when(entity.getItemStack()).thenReturn(stack);
        Mockito.when(event.getItemDrop()).thenReturn(entity);
        return event;
    }

    @Test
    void theOpenBoxCannotBeDropped() {
        open();
        PlayerDropItemEvent event = drop(this.openBox);

        this.listener.onDrop(event);

        Mockito.verify(event).setCancelled(true);
    }

    @Test
    void anythingElseCanBeDroppedWhileABoxIsOpen() {
        open();
        PlayerDropItemEvent stoneDrop = drop(this.stone);
        PlayerDropItemEvent staleDrop = drop(this.staleBox);

        this.listener.onDrop(stoneDrop);
        this.listener.onDrop(staleDrop);

        Mockito.verify(stoneDrop, Mockito.never()).setCancelled(true);
        Mockito.verify(staleDrop, Mockito.never()).setCancelled(true);
    }

    @Test
    void aBoxCarryingTheTagOfAnEndedSessionCanBeDropped() {
        PlayerDropItemEvent event = drop(this.openBox);

        this.listener.onDrop(event);

        Mockito.verify(event, Mockito.never()).setCancelled(true);
    }

    // Interacting: right-click on air opens; with a box open, nothing is used.

    private PlayerInteractEvent interact(Action action, EquipmentSlot hand, Event.Result useItem) {
        PlayerInteractEvent event = playerEvent(PlayerInteractEvent.class);
        Mockito.when(event.getAction()).thenReturn(action);
        Mockito.when(event.getHand()).thenReturn(hand);
        Mockito.when(event.useItemInHand()).thenReturn(useItem);
        return event;
    }

    @Test
    void rightClickingAirOpensTheBoxAndCancelsTheUse() {
        Mockito.when(this.boxSessions.open(this.player, EquipmentSlot.HAND)).thenReturn(true);
        PlayerInteractEvent event = interact(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND, Event.Result.DEFAULT);

        this.listener.onInteract(event);

        Mockito.verify(event).setCancelled(true);
    }

    @Test
    void anItemThatIsNotABoxIsLeftToTheServer() {
        PlayerInteractEvent event = interact(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND, Event.Result.DEFAULT);

        this.listener.onInteract(event);

        Mockito.verify(this.boxSessions).open(this.player, EquipmentSlot.HAND);
        Mockito.verify(event, Mockito.never()).setCancelled(true);
    }

    @Test
    void aVetoByAnotherPluginOpensNothing() {
        this.listener.onInteract(interact(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND, Event.Result.DENY));

        Mockito.verify(this.boxSessions, Mockito.never()).open(ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void withoutThePermissionNothingOpens() {
        Mockito.when(this.player.hasPermission(PocketShulkerListener.USE_PERMISSION)).thenReturn(false);

        this.listener.onInteract(interact(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND, Event.Result.DEFAULT));

        Mockito.verify(this.boxSessions, Mockito.never()).open(ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void onlyARightClickOnAirOpens() {
        for (Action action : new Action[] {Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_AIR, Action.LEFT_CLICK_BLOCK, Action.PHYSICAL}) {
            this.listener.onInteract(interact(action, EquipmentSlot.HAND, Event.Result.DEFAULT));
        }
        this.listener.onInteract(interact(Action.RIGHT_CLICK_AIR, null, Event.Result.DEFAULT));

        Mockito.verify(this.boxSessions, Mockito.never()).open(ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void withABoxOpenEveryClickIsCancelledAndNothingOpens() {
        open();
        for (Action action : new Action[] {Action.RIGHT_CLICK_AIR, Action.RIGHT_CLICK_BLOCK, Action.LEFT_CLICK_AIR, Action.LEFT_CLICK_BLOCK}) {
            PlayerInteractEvent event = interact(action, EquipmentSlot.HAND, Event.Result.DEFAULT);

            this.listener.onInteract(event);

            Mockito.verify(event).setCancelled(true);
        }
        Mockito.verify(this.boxSessions, Mockito.never()).open(ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void withABoxOpenAPressurePlateStillWorks() {
        open();
        PlayerInteractEvent event = interact(Action.PHYSICAL, null, Event.Result.DEFAULT);

        this.listener.onInteract(event);

        Mockito.verify(event, Mockito.never()).setCancelled(ArgumentMatchers.anyBoolean());
    }

    // Windows: a box window belongs to its live session alone.

    @Test
    void aBoxWindowOpensOnlyForItsOwnLiveSession() {
        InventoryOpenEvent own = Mockito.mock(InventoryOpenEvent.class);
        Mockito.when(own.getPlayer()).thenReturn(this.player);
        Mockito.when(own.getInventory()).thenReturn(this.view);
        Inventory retiredWindow = boxWindow();
        InventoryOpenEvent retired = Mockito.mock(InventoryOpenEvent.class);
        Mockito.when(retired.getPlayer()).thenReturn(this.player);
        Mockito.when(retired.getInventory()).thenReturn(retiredWindow);
        open();

        this.listener.onOpen(own);
        this.listener.onOpen(retired);

        Mockito.verify(own, Mockito.never()).setCancelled(true);
        Mockito.verify(retired).setCancelled(true);
        // Once, for the refused one: the server has already closed what the client still shows.
        Mockito.verify(this.closes).accept(this.player);
    }

    @Test
    void aBoxWindowCannotBeReopenedOnceItsSessionHasEnded() {
        InventoryOpenEvent event = Mockito.mock(InventoryOpenEvent.class);
        Mockito.when(event.getPlayer()).thenReturn(this.player);
        Mockito.when(event.getInventory()).thenReturn(this.view);

        this.listener.onOpen(event);

        Mockito.verify(event).setCancelled(true);
    }

    private InventoryClickEvent click(Inventory top, ClickType type, ItemStack current, ItemStack cursor, int hotbar) {
        InventoryClickEvent event = Mockito.mock(InventoryClickEvent.class);
        InventoryView window = Mockito.mock(InventoryView.class);
        Mockito.when(window.getTopInventory()).thenReturn(top);
        Mockito.when(event.getView()).thenReturn(window);
        Mockito.when(event.getWhoClicked()).thenReturn(this.player);
        Mockito.when(event.getClick()).thenReturn(type);
        Mockito.when(event.getCurrentItem()).thenReturn(current);
        Mockito.when(event.getCursor()).thenReturn(cursor);
        Mockito.when(event.getHotbarButton()).thenReturn(hotbar);
        return event;
    }

    @Test
    void anyClickInABoxWindowWhoseSessionHasEndedIsCancelled() {
        InventoryClickEvent event = click(this.view, ClickType.LEFT, this.stone, null, -1);

        this.listener.onClick(event);

        Mockito.verify(event).setCancelled(true);
    }

    @Test
    void clicksThatWouldMoveTheOpenBoxAreCancelledAndOthersAreNot() {
        open();
        Mockito.when(this.inventory.getItem(3)).thenReturn(this.openBox);
        Mockito.when(this.inventory.getItemInOffHand()).thenReturn(this.stone);
        InventoryClickEvent onBox = click(this.view, ClickType.LEFT, this.openBox, null, -1);
        InventoryClickEvent numberKeyToBox = click(this.view, ClickType.NUMBER_KEY, this.stone, null, 3);
        InventoryClickEvent numberKeyElsewhere = click(this.view, ClickType.NUMBER_KEY, this.stone, null, 4);
        InventoryClickEvent onStone = click(this.view, ClickType.SHIFT_LEFT, this.stone, null, -1);
        InventoryClickEvent onStaleBox = click(this.view, ClickType.LEFT, this.staleBox, null, -1);

        for (InventoryClickEvent event : new InventoryClickEvent[] {onBox, numberKeyToBox, numberKeyElsewhere, onStone, onStaleBox}) {
            this.listener.onClick(event);
        }

        Mockito.verify(onBox).setCancelled(true);
        Mockito.verify(numberKeyToBox).setCancelled(true);
        Mockito.verify(numberKeyElsewhere, Mockito.never()).setCancelled(true);
        Mockito.verify(onStone, Mockito.never()).setCancelled(true);
        Mockito.verify(onStaleBox, Mockito.never()).setCancelled(true);
    }

    @Test
    void theOffHandKeyIsCancelledOnlyWhenTheBoxIsInTheOffHand() {
        open();
        Mockito.when(this.inventory.getItemInOffHand()).thenReturn(this.openBox);
        InventoryClickEvent event = click(this.view, ClickType.SWAP_OFFHAND, this.stone, null, -1);

        this.listener.onClick(event);

        Mockito.verify(event).setCancelled(true);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDragOfTheOpenBoxOrIntoARetiredWindowIsCancelled(boolean retired) {
        open();
        Inventory top = retired ? boxWindow() : this.view;
        InventoryDragEvent event = Mockito.mock(InventoryDragEvent.class);
        InventoryView window = Mockito.mock(InventoryView.class);
        Mockito.when(window.getTopInventory()).thenReturn(top);
        Mockito.when(event.getView()).thenReturn(window);
        Mockito.when(event.getWhoClicked()).thenReturn(this.player);
        Mockito.when(event.getOldCursor()).thenReturn(retired ? this.stone : this.openBox);

        this.listener.onDrag(event);

        Mockito.verify(event).setCancelled(true);
    }

    @Test
    void aDragOfAnythingElseInTheLiveWindowIsAllowed() {
        open();
        InventoryDragEvent event = Mockito.mock(InventoryDragEvent.class);
        InventoryView window = Mockito.mock(InventoryView.class);
        Mockito.when(window.getTopInventory()).thenReturn(this.view);
        Mockito.when(event.getView()).thenReturn(window);
        Mockito.when(event.getWhoClicked()).thenReturn(this.player);
        Mockito.when(event.getOldCursor()).thenReturn(this.stone);

        this.listener.onDrag(event);

        Mockito.verify(event, Mockito.never()).setCancelled(true);
    }
}
