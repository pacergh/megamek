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

import java.io.File;
import java.util.List;

import megamek.common.Hex;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.board.Board;
import megamek.common.board.BoardType;
import megamek.common.board.Coords;
import megamek.common.enums.GamePhase;
import megamek.common.equipment.EquipmentType;
import megamek.common.game.Game;
import megamek.common.game.GameTurn;
import megamek.common.loaders.MekFileParser;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Crew;
import megamek.common.units.CrewType;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import megamek.common.enums.Gender;

/**
 * The self-contained fallback harness: a hand-built two-player, two-unit Total Warfare game that exercises the view
 * model without a server, network or bots. Unit files come from the engine's own test resources.
 */
final class SampleGames {

    static final String RIFLEMAN_LIKE = "testresources/data/mekfiles/Archer ARC-2R.mtf";
    static final String ATLAS = "testresources/data/mekfiles/Atlas AS7-D.mtf";

    static final int WIDTH = 16;
    static final int HEIGHT = 17;

    private SampleGames() {}

    static Entity loadUnit(String path) {
        EquipmentType.initializeTypes();
        try {
            Entity entity = new MekFileParser(new File(path)).getEntity();
            if (entity == null) {
                throw new IllegalStateException("No entity in " + path);
            }
            return entity;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load " + path, e);
        }
    }

    /** A 16x17 board: plain hexes with a level-2 hill at (5,5), light woods at (7,8) and a water hex at (2,14). */
    static Board board() {
        Hex[] hexes = new Hex[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                hexes[y * WIDTH + x] = new Hex(0, "", "", new Coords(x, y));
            }
        }
        hexes[5 * WIDTH + 5] = new Hex(2, "", "", new Coords(5, 5));
        hexes[8 * WIDTH + 7] = new Hex(0, "woods:1;foliage_elev:2", "", new Coords(7, 8));
        hexes[14 * WIDTH + 2] = new Hex(-1, "water:1", "", new Coords(2, 14));
        // A road running north (exit bit 0) to south (exit bit 3): exits 1 + 8 = 9.
        hexes[10 * WIDTH + 12] = new Hex(0, "road:1:9", "", new Coords(12, 10));
        Board board = new Board(WIDTH, HEIGHT, hexes);
        board.setBoardType(BoardType.GROUND);
        return board;
    }

    /** A small second map (board id 1) for multi-board games: 4x3 clear hexes with a level-1 hex at (1,1). */
    static Board secondBoard() {
        Hex[] hexes = new Hex[4 * 3];
        for (int y = 0; y < 3; y++) {
            for (int x = 0; x < 4; x++) {
                hexes[y * 4 + x] = new Hex((x == 1 && y == 1) ? 1 : 0, "", "", new Coords(x, y));
            }
        }
        Board board = new Board(4, 3, hexes);
        board.setBoardType(BoardType.GROUND);
        board.setBoardId(1);
        return board;
    }

    /**
     * The reports the engine writes for one weapon attack (WeaponHandler / TWGameManager.handleAttacks): announce,
     * weapon at target, to-hit, roll, hit, damage.
     */
    static List<Report> weaponFire(Entity attacker, Entity target) {
        Report announce = new Report(3100); // "Weapons fire for <data> (<data>)"
        announce.subject = attacker.getId();
        announce.addDesc(attacker);
        Report weapon = new Report(3115); // "<data> at <data> (<data>);"
        weapon.subject = attacker.getId();
        weapon.add("Medium Laser");
        weapon.addDesc(target);
        Report needs = new Report(3150); // " needs <data>,"
        needs.subject = attacker.getId();
        needs.add(8);
        Report rolls = new Report(3155); // "rolls <data> :"
        rolls.subject = attacker.getId();
        rolls.add(9);
        Report hits = new Report(3390); // "hits."
        hits.subject = attacker.getId();
        Report damage = new Report(6065); // "<data> (<data>) takes <data> damage to <data>."
        damage.subject = target.getId();
        damage.addDesc(target);
        damage.add(5);
        damage.add("CT");
        return List.of(announce, weapon, needs, rolls, hits, damage);
    }

    /** Two players, one 'Mek each, mid-game: round 3, movement phase, Alice to move; Bob's Atlas is damaged. */
    static Game twoUnitGame() {
        Game game = new Game();
        game.initializeRulesManager(OptionsConstants.RULES_CORE);
        game.setBoard(board());

        Player alice = new Player(0, "Alice");
        alice.setTeam(1);
        game.addPlayer(0, alice);
        Player bob = new Player(1, "Bob");
        bob.setTeam(2);
        game.addPlayer(1, bob);

        Entity archer = loadUnit(RIFLEMAN_LIKE);
        archer.setId(101);
        archer.setOwner(alice);
        archer.setCrew(new Crew(CrewType.SINGLE, "Natasha Kerensky", 1, 2, 3, Gender.FEMALE, false, null));
        archer.setPosition(new Coords(4, 12));
        archer.setFacing(1);
        archer.setDeployed(true);
        game.addEntity(archer);

        Entity atlas = loadUnit(ATLAS);
        atlas.setId(202);
        atlas.setOwner(bob);
        atlas.setCrew(new Crew(CrewType.SINGLE, "Grayson Carlyle", 1, 3, 4, Gender.MALE, false, null));
        atlas.setPosition(new Coords(10, 3));
        atlas.setFacing(3);
        atlas.setDeployed(true);
        atlas.heat = 7;
        atlas.setArmor(atlas.getArmor(Mek.LOC_CENTER_TORSO) - 5, Mek.LOC_CENTER_TORSO);
        atlas.getCrew().setHits(2, 0);
        game.addEntity(atlas);

        // GameReports stores rounds positionally, so reports must be added round by round as a real game does.
        for (int round = 1; round <= 3; round++) {
            game.setCurrentRound(round);
            Report report = new Report(1000); // "<B>Initiative Phase for Round #<data></B>"
            report.add(round);
            game.addReports(List.of(report));
        }
        game.addReports(weaponFire(archer, atlas));
        game.setPhase(GamePhase.MOVEMENT);
        game.setTurnVector(List.of(new GameTurn(alice.getId()), new GameTurn(bob.getId())));
        game.setTurnIndex(0, Player.PLAYER_NONE);
        return game;
    }
}
