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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * MegaMek unit icons in the web client: looked up with the engine's mekset rules from the operator's art directory,
 * served only when a lookup resolved them, and always with the attribution page.
 */
class UnitArtTest {

    static final File ENGINE_ART = new File("data/images/units");

    @TempDir
    Path temp;

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    @AfterEach
    void artOff() {
        UnitArt.install(null);
    }

    @Test
    void iconsFollowTheEnginesMeksetRules() throws Exception {
        UnitArt art = UnitArt.load(ENGINE_ART);
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        // chassis matches in mekset.txt: "Wolverine" -> meks/Wolverine.png, "Shadow Hawk" -> meks/Shadowhawk.png
        assertEquals("/art/units/meks/Wolverine.png", art.icon(game.getEntity(101)));
        assertEquals("/art/units/meks/Shadowhawk.png", art.icon(game.getEntity(201)));
        assertNotNull(art.file("meks/Wolverine.png"), "a resolved icon is served");
        assertNull(art.file("meks/Atlas.png"), "nothing that no unit resolved to is served");

        assertFalse(art.credits().isEmpty());
        assertTrue(art.credits().contains("Ben Mazur"));
        assertTrue(art.credits().stream().noneMatch(c -> c.contains("@")), "credits name people, not addresses");
    }

    @Test
    void theViewModelCarriesTheIconOnlyWhenArtIsOn() throws Exception {
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        assertNull(ViewModelBuilder.unit(game.getEntity(101), false).icon(), "art off: glyph tokens");
        UnitArt.install(UnitArt.load(ENGINE_ART));
        assertEquals("/art/units/meks/Wolverine.png", ViewModelBuilder.unit(game.getEntity(101), false).icon());
    }

    @Test
    void missingOrEscapingFilesGetNoIcon() throws Exception {
        Path dir = Files.createDirectories(temp.resolve("units"));
        Files.writeString(dir.resolve("mekset.txt"), """
              # Credits:
              # Someone someone@example.test
              # artist@example.test

              exact "Wolverine WVR-6R" "../outside.png"
              exact "Shadow Hawk SHD-2H" "meks/missing.png"
              """);
        Files.write(temp.resolve("outside.png"), new byte[] { 1 });
        UnitArt art = UnitArt.load(dir.toFile());
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        assertNull(art.icon(game.getEntity(101)), "a path out of the art directory is refused");
        assertNull(art.icon(game.getEntity(201)), "a missing file falls back to the glyph");
        assertEquals(java.util.List.of("Someone", "artist"), art.credits());
    }

    @Test
    void theArtDirectoryIsTheOperatorsChoice() {
        File explicit = new File("/srv/mm-data/data/images/units");
        assertEquals(explicit, UnitArt.locate(explicit, Map.of(UnitArt.ENV_DIR, "/elsewhere")));
        assertEquals(new File("/elsewhere"), UnitArt.locate(null, Map.of(UnitArt.ENV_DIR, "/elsewhere")));
        assertEquals(ENGINE_ART, UnitArt.locate(null, Map.of()), "the engine's own data/images/units by default");
    }

    @Test
    void theGatewayServesResolvedIconsAndTheCredits() throws Exception {
        UnitArt art = UnitArt.load(ENGINE_ART);
        UnitArt.install(art);
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        String icon = art.icon(game.getEntity(201));
        GatewayServer gateway = new GatewayServer("127.0.0.1", 0).start();
        try {
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + gateway.port();
            HttpResponse<byte[]> image = http.send(HttpRequest.newBuilder(URI.create(base + icon)).build(),
                  HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, image.statusCode());
            assertEquals("image/png", image.headers().firstValue("Content-Type").orElse(""));
            assertEquals(Files.size(new File(ENGINE_ART, "meks/Shadowhawk.png").toPath()), image.body().length);

            HttpResponse<String> unresolved = http.send(HttpRequest.newBuilder(
                  URI.create(base + UnitArt.PATH + "meks/Atlas.png")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(404, unresolved.statusCode());
            HttpResponse<String> traversal = http.send(HttpRequest.newBuilder(
                  URI.create(base + UnitArt.PATH + "..%2F..%2Fmekfiles%2Funits.cache")).build(),
                  HttpResponse.BodyHandlers.ofString());
            assertEquals(404, traversal.statusCode());

            HttpResponse<String> credits = http.send(HttpRequest.newBuilder(URI.create(base + UnitArt.CREDITS_PATH))
                  .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, credits.statusCode());
            assertTrue(credits.body().contains("CC BY-NC-SA 4.0"));
            assertTrue(credits.body().contains(UnitArt.LICENSE_URL));
            assertTrue(credits.body().contains("non-commercial"));
            assertTrue(credits.body().contains("same license"), "ShareAlike is stated");
            assertTrue(credits.body().contains("Ben Mazur"));

            UnitArt.install(null);
            HttpResponse<String> off = http.send(HttpRequest.newBuilder(URI.create(base + UnitArt.CREDITS_PATH))
                  .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(404, off.statusCode());
        } finally {
            gateway.close();
        }
    }

    @Test
    void helloTellsTheClientToShowTheAttribution() throws Exception {
        assertTrue(Frames.hello(1, true, true, true, false, true).contains("\"unitArt\":true"));
        assertTrue(Frames.hello(1, true, true, true, false, false).contains("\"unitArt\":false"));
    }
}
