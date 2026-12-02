package com.minecraftcitiesnetwork.pocketshulker;

import java.util.List;
import java.util.UUID;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class SessionsTest {

    private final Inventory view = Mockito.mock(Inventory.class);

    @Test
    void aSecondSessionForTheSamePlayerIsRefused() {
        Sessions sessions = new Sessions();
        UUID player = UUID.randomUUID();
        Session first = new Session(UUID.randomUUID(), player, this.view);

        Assertions.assertTrue(sessions.start(first));
        Assertions.assertFalse(sessions.start(new Session(UUID.randomUUID(), player, this.view)));
        Assertions.assertEquals(first, sessions.get(player));
    }

    @Test
    void twoPlayersEachHaveTheirOwnSession() {
        Sessions sessions = new Sessions();

        Assertions.assertTrue(sessions.start(new Session(UUID.randomUUID(), UUID.randomUUID(), this.view)));
        Assertions.assertTrue(sessions.start(new Session(UUID.randomUUID(), UUID.randomUUID(), this.view)));
        Assertions.assertEquals(2, sessions.all().size());
    }

    @Test
    void aSessionEndsOnlyOnce() {
        Sessions sessions = new Sessions();
        Session session = new Session(UUID.randomUUID(), UUID.randomUUID(), this.view);
        sessions.start(session);

        Assertions.assertEquals(session, sessions.end(session.player()));
        Assertions.assertNull(sessions.end(session.player()));
        Assertions.assertNull(sessions.get(session.player()));
    }

    @Test
    void endingAPlayerWithNoSessionFindsNothing() {
        Assertions.assertNull(new Sessions().end(UUID.randomUUID()));
    }

    @Test
    void allIsACopyOfWhatIsOpen() {
        Sessions sessions = new Sessions();
        Session session = new Session(UUID.randomUUID(), UUID.randomUUID(), this.view);
        sessions.start(session);

        List<Session> all = sessions.all();
        sessions.end(session.player());

        Assertions.assertEquals(List.of(session), all);
        Assertions.assertTrue(sessions.all().isEmpty());
    }
}
