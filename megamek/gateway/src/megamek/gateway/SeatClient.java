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

import megamek.client.Client;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.compute.Compute;
import megamek.common.event.GameCFREvent;
import megamek.common.event.GameListenerAdapter;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * The engine-side half of a browser player's seat: a regular MegaMek {@link Client} connected to the server over
 * loopback under the player's name, exactly like a Java client. The server therefore treats the seat like any other
 * connection: it filters what it sends (double-blind, hidden units, obscured reports) and validates every packet the
 * seat sends. The gateway builds the player's view from this client's game and turns browser commands into this
 * client's ordinary send methods.
 *
 * <p>Client feedback requests (the server asking a client to choose, e.g. which missile an AMS engages) are answered
 * at once with the engine's own default, as a bot does, so the game never waits on a browser for them.</p>
 */
class SeatClient extends Client {
    private static final MMLogger LOGGER = MMLogger.create(SeatClient.class);

    SeatClient(String playerName, String host, int port) {
        super(playerName, host, port);
        getGame().addGameListener(new GameListenerAdapter() {
            @Override
            public void gameClientFeedbackRequest(GameCFREvent event) {
                answer(event);
            }
        });
    }

    /** A seat draws nothing, so it caches no unit images (that would load the whole hex tile set). */
    @Override
    protected void cacheImgTag(Entity entity) {
        // Deliberately empty.
    }

    @Override
    protected boolean keepGameLog() {
        return false;
    }

    private void answer(GameCFREvent event) {
        LOGGER.info("Seat {} answers {} with the engine default", getName(), event.getCFRType());
        switch (event.getCFRType()) {
            case CFR_DOMINO_EFFECT -> sendDominoCFRResponse(null);
            case CFR_AMS_ASSIGN -> {
                // The same pick as the auto_ams game option and the bots: the attack with the highest expected damage.
                WeaponAttackAction waa = Compute.getHighestExpectedDamage(getGame(), event.getWAAs(), true);
                sendAMSAssignCFRResponse(new int[] { event.getWAAs().indexOf(waa) });
            }
            case CFR_APDS_ASSIGN -> {
                WeaponAttackAction waa = Compute.getHighestExpectedDamage(getGame(), event.getWAAs(), true);
                sendAPDSAssignCFRResponse(event.getWAAs().indexOf(waa));
            }
            case CFR_HIDDEN_PBS -> sendHiddenPBSCFRResponse(null);
            case CFR_TELEGUIDED_TARGET -> sendTelemissileTargetCFRResponse(0);
            case CFR_TAG_TARGET -> sendTAGTargetCFRResponse(0);
            default -> LOGGER.warn("Seat {} cannot answer feedback request {}", getName(), event.getCFRType());
        }
    }
}
