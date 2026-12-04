package com.minecraftcitiesnetwork.pocketshulker;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * Reading an escrow another plugin, a data editor or an older version has left unreadable. It
 * must never throw: a throw here stopped the player opening any box, for good.
 */
class EscrowTest {

    private static final NamespacedKey SESSION = new NamespacedKey("pocketshulker", "escrow_session");
    private static final NamespacedKey SLOT_0 = new NamespacedKey("pocketshulker", "escrow_slot_0");

    private final Player player = Mockito.mock(Player.class);
    private final PersistentDataContainer data = Mockito.mock(PersistentDataContainer.class);
    private final List<LogRecord> logged = new ArrayList<>();
    private Escrow escrow;

    @BeforeEach
    void setUp() {
        Mockito.when(this.player.getPersistentDataContainer()).thenReturn(this.data);
        Mockito.when(this.player.getName()).thenReturn("tester");
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                EscrowTest.this.logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        this.escrow = new Escrow("pocketshulker", bytes -> {
            // What an item a datapack or version change has removed does.
            throw new IllegalArgumentException("unknown item");
        }, logger);
    }

    @Test
    void aSessionIdThatIsNotAUuidIsReadAsUnknown() {
        Mockito.when(this.data.has(SESSION)).thenReturn(true);
        Mockito.when(this.data.get(SESSION, PersistentDataType.STRING)).thenReturn("not-a-uuid");

        Escrow.Entry entry = this.escrow.read(this.player);

        Assertions.assertNotNull(entry);
        Assertions.assertNull(entry.session());
    }

    @Test
    void aSessionIdStoredAsAnotherTypeIsReadAsUnknown() {
        Mockito.when(this.data.has(SESSION)).thenReturn(true);
        Mockito.when(this.data.get(SESSION, PersistentDataType.STRING)).thenThrow(new IllegalArgumentException("wrong type"));

        Escrow.Entry entry = this.escrow.read(this.player);

        Assertions.assertNotNull(entry);
        Assertions.assertNull(entry.session());
    }

    @Test
    void anEscrowIsPresentWhateverItsSessionKeyHolds() {
        Mockito.when(this.data.has(SESSION)).thenReturn(true);
        Mockito.when(this.data.get(SESSION, PersistentDataType.STRING)).thenThrow(new IllegalArgumentException("wrong type"));

        Assertions.assertTrue(this.escrow.has(this.player));
    }

    @Test
    void noSessionKeyMeansNoEscrow() {
        Assertions.assertFalse(this.escrow.has(this.player));
        Assertions.assertNull(this.escrow.read(this.player));
    }

    @Test
    void aSlotThatCannotBeReadIsSkippedAndItsBytesLogged() {
        Mockito.when(this.data.has(SESSION)).thenReturn(true);
        Mockito.when(this.data.get(SESSION, PersistentDataType.STRING)).thenReturn("not-a-uuid");
        Mockito.when(this.data.get(SLOT_0, PersistentDataType.BYTE_ARRAY)).thenReturn(new byte[] {1, 2, 3});

        Escrow.Entry entry = this.escrow.read(this.player);

        Assertions.assertNotNull(entry);
        Assertions.assertNull(entry.contents()[0]);
        Assertions.assertTrue(this.logged.stream().anyMatch(record -> record.getLevel() == Level.SEVERE
                && record.getMessage().contains("slot 0") && record.getMessage().contains("AQID")),
                "the unreadable slot's bytes, base64, are in the log so an admin can restore them");
    }
}
