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

import java.io.ObjectInputFilter;

import megamek.MMConstants;
import megamek.client.bot.AIType;
import megamek.client.bot.BotClient;
import megamek.client.bot.BotFactory;
import megamek.client.bot.princess.BehaviorSettingsFactory;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.logging.MMLogger;

/**
 * A Java client for cross-play checks, in its own JVM: connects to a MegaMek server over TCP and takes a player's seat
 * by name, exactly as a MegaMek GUI client does, then plays it with Princess (a {@code megamek.client.Client} that
 * sends the same packets a human's GUI client sends). Use it to play a browser seat against a Java seat without
 * clicking through the Swing client.
 *
 * <pre>
 *   --host H     server host (default 127.0.0.1)
 *   --port N     server port (default 2346)
 *   --name NAME  the player (seat) to take, e.g. "Blue Team"
 * </pre>
 *
 * For a human at the Java side instead, start the regular client: {@code java -jar MegaMek.jar -client -server localhost
 * -port 2346 -playername "Blue Team"}.
 */
public final class JavaSeatMain {
    private static final MMLogger LOGGER = MMLogger.create(JavaSeatMain.class);

    private JavaSeatMain() {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        String host = MMConstants.LOCALHOST_IP;
        int port = MMConstants.DEFAULT_PORT;
        String name = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host" -> host = args[++i];
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--name" -> name = args[++i];
                default -> throw new IllegalArgumentException("Unknown option " + args[i]);
            }
        }
        if (name == null) {
            throw new IllegalArgumentException("--name is required (the player whose seat to take)");
        }
        BotClient client = BotFactory.createBot(AIType.PRINCESS, name, host, port,
              BehaviorSettingsFactory.getInstance().DEFAULT_BEHAVIOR);
        if (!client.connect()) {
            LOGGER.fatal("Could not connect to {}:{}", host, port);
            System.exit(1);
        }
        long deadline = System.currentTimeMillis() + 20_000;
        while ((client.getLocalPlayer() == null) && (System.currentTimeMillis() < deadline)) {
            Thread.sleep(50);
        }
        if (client.getLocalPlayer() == null) {
            LOGGER.fatal("The server gave {} no player slot", name);
            System.exit(1);
        }
        if (!client.getLocalPlayer().getName().equals(name)) {
            LOGGER.warn("Seat '{}' was taken; the server made this client '{}' instead", name,
                  client.getLocalPlayer().getName());
        }
        client.sendPlayerInfo();
        LOGGER.info("Java client playing {} (#{}) on {}:{}", client.getLocalPlayer().getName(),
              client.getLocalPlayer().getId(), host, port);
        while (client.isConnected()) {
            Thread.sleep(1000);
        }
        LOGGER.info("Java client for {} disconnected", name);
        System.exit(0);
    }
}
