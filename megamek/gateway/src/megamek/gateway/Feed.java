/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MegaMek.
 *
 * MegaMek is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MegaMek is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MegaMek was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */

package megamek.gateway;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

import io.javalin.websocket.WsContext;

/**
 * One stream of frames: the spectator feed, or one seated player's feed. Remembers the latest board and state frame
 * so a connection that subscribes later (or asks to resync) gets the map before the state, and broadcasts every new
 * frame to its subscribers through the gateway's single sender.
 */
final class Feed {

    private final String name;
    private final BiConsumer<WsContext, String> sender;
    private final Set<WsContext> subscribers = ConcurrentHashMap.newKeySet();
    private volatile String latestBoards;
    private volatile String latestSnapshot;

    Feed(String name, BiConsumer<WsContext, String> sender) {
        this.name = name;
        this.sender = sender;
    }

    String name() {
        return name;
    }

    void publishBoards(String boardsJson) {
        latestBoards = boardsJson;
        broadcast(boardsJson);
    }

    void publishSnapshot(String snapshotJson) {
        latestSnapshot = snapshotJson;
        broadcast(snapshotJson);
    }

    void broadcast(String frame) {
        for (WsContext ctx : subscribers) {
            sender.accept(ctx, frame);
        }
    }

    /** Adds a subscriber and sends it the latest board frame, then the latest state. */
    void subscribe(WsContext ctx) {
        subscribers.add(ctx);
        sendLatest(ctx);
    }

    void unsubscribe(WsContext ctx) {
        subscribers.remove(ctx);
    }

    /** The latest board frame (if any), then the latest state, so a state never arrives before its map. */
    boolean sendLatest(WsContext ctx) {
        String boards = latestBoards;
        String snapshot = latestSnapshot;
        if (boards != null) {
            sender.accept(ctx, boards);
        }
        if (snapshot != null) {
            sender.accept(ctx, snapshot);
        }
        return snapshot != null;
    }

    String latestBoards() {
        return latestBoards;
    }

    String latestSnapshot() {
        return latestSnapshot;
    }

    int subscriberCount() {
        return subscribers.size();
    }
}
