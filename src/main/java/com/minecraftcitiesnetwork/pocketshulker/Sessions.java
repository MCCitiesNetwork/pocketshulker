package com.minecraftcitiesnetwork.pocketshulker;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The open boxes, one per player at most. Main thread only.
 *
 * <p>{@link #end} removes the session before the caller does anything with it, so whichever
 * event ends a session first does the restoring, and any later one finds nothing. That is what
 * makes the order in which the server fires close, death and quit not matter.
 */
public final class Sessions {

    private final Map<UUID, Session> byPlayer = new HashMap<>();

    /** Registers the session; false, and nothing changes, if the player already has one. */
    public boolean start(@NotNull Session session) {
        return this.byPlayer.putIfAbsent(session.player(), session) == null;
    }

    public @Nullable Session get(@NotNull UUID player) {
        return this.byPlayer.get(player);
    }

    /** Removes and returns the player's session; null if there is none, including the second time. */
    public @Nullable Session end(@NotNull UUID player) {
        return this.byPlayer.remove(player);
    }

    /** A copy, so a caller may end sessions while going through it. */
    public @NotNull List<Session> all() {
        return List.copyOf(this.byPlayer.values());
    }
}
