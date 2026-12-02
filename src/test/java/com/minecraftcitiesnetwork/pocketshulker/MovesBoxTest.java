package com.minecraftcitiesnetwork.pocketshulker;

import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class MovesBoxTest {

    @ParameterizedTest
    @EnumSource(ClickType.class)
    void anyClickOnTheBoxItselfMovesIt(ClickType click) {
        Assertions.assertTrue(PocketShulkerListener.movesBox(click, true, false, false, false));
    }

    @ParameterizedTest
    @EnumSource(ClickType.class)
    void anyClickWithTheBoxOnTheCursorMovesIt(ClickType click) {
        Assertions.assertTrue(PocketShulkerListener.movesBox(click, false, true, false, false));
    }

    @Test
    void aNumberKeyMovesTheBoxOnlyWhenItSitsOnThatHotbarSlot() {
        Assertions.assertTrue(PocketShulkerListener.movesBox(ClickType.NUMBER_KEY, false, false, true, false));
        Assertions.assertFalse(PocketShulkerListener.movesBox(ClickType.NUMBER_KEY, false, false, false, false));
    }

    @ParameterizedTest
    @EnumSource(value = ClickType.class, names = "NUMBER_KEY", mode = EnumSource.Mode.EXCLUDE)
    void onlyANumberKeyReachesTheHotbarSlot(ClickType click) {
        Assertions.assertFalse(PocketShulkerListener.movesBox(click, false, false, true, false));
    }

    @Test
    void anOffHandSwapMovesTheBoxOnlyWhenItIsInTheOffHand() {
        Assertions.assertTrue(PocketShulkerListener.movesBox(ClickType.SWAP_OFFHAND, false, false, false, true));
        Assertions.assertFalse(PocketShulkerListener.movesBox(ClickType.SWAP_OFFHAND, false, false, false, false));
    }

    @ParameterizedTest
    @EnumSource(value = ClickType.class, names = "SWAP_OFFHAND", mode = EnumSource.Mode.EXCLUDE)
    void onlyAnOffHandSwapReachesTheOffHand(ClickType click) {
        Assertions.assertFalse(PocketShulkerListener.movesBox(click, false, false, false, true));
    }

    @ParameterizedTest
    @EnumSource(ClickType.class)
    void aClickThatTouchesNoBoxIsAllowed(ClickType click) {
        Assertions.assertFalse(PocketShulkerListener.movesBox(click, false, false, false, false));
    }
}
