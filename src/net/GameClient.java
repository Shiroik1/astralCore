package net;

import com.esotericsoftware.kryonet.Client;
import com.esotericsoftware.kryonet.Connection;
import com.esotericsoftware.kryonet.Listener;

import entity.Entity;
import entity.MageEffect;
import entity.Player;
import entity.RangerEffect;

import main.Gamepanel;
import main.Log;

import monster.MON_GreenSlime;
import monster.MON_SlimeBoss;
import monster.MonsterType;

import world.InnInterior;
import world.WorldObject;

import java.awt.*;
import java.io.IOException;
import java.util.concurrent.ConcurrentLinkedQueue;

public class GameClient {
    private Gamepanel gp;
    private Client client;
    private ConcurrentLinkedQueue<WorldSnapshot> pendingSnapshots = new ConcurrentLinkedQueue<>();
    private ConcurrentLinkedQueue<JoinAccepted> pendingJoinAccepted = new ConcurrentLinkedQueue<>();
    private ConcurrentLinkedQueue<GameEvent> pendingEvents = new ConcurrentLinkedQueue<>();
    private boolean warnedSceneryMismatch = false;

    private volatile boolean hostLost = false;
    private boolean joinComplete;

    /** Creates a GameClient instance and initializes the state required by its collaborators. */
    public GameClient(Gamepanel gp) {
        this.gp = gp;
    }

    /** Performs the connect operation for GameClient. */
    public void connect(String hostAddress, int port) throws IOException {
        client = new Client(NetworkRegistration.BUFFER_BYTES, NetworkRegistration.BUFFER_BYTES);
        NetworkRegistration.register(client);
        client.start();
        Log.debug(
                "[CLIENT] client.start() done, attempting connect to " + hostAddress + ":" + port);

        client.addListener(
                new Listener() {
                    /** Performs the connected operation for . */
                    @Override
                    public void connected(Connection connection) {
                        System.out.println("[CLIENT] connected() fired");
                    }

                    /** Performs the disconnected operation for . */
                    @Override
                    public void disconnected(Connection connection) {
                        Log.debug("[CLIENT] disconnected() fired");
                        hostLost = true;
                    }

                    /** Performs the received operation for . */
                    @Override
                    public void received(Connection connection, Object object) {
                        if (object instanceof JoinAccepted accepted) {
                            pendingJoinAccepted.add(accepted);
                        }
                        if (object instanceof WorldSnapshot snapshot) {
                            pendingSnapshots.add(snapshot);
                        }
                        if (object instanceof GameEvent event) {
                            pendingEvents.add(event);
                        }
                    }
                });

        client.connect(5000, hostAddress, port);
        Log.debug("[CLIENT] client.connect() call itself returned (no exception thrown)");

        JoinRequest request = new JoinRequest();
        request.playerName = gp.localPlayer().playerName;
        request.playerClass = gp.localPlayer().playerClass;
        request.gender = gp.localPlayer().gender;
        request.characterState = save.CharacterState.capture(gp, gp.localPlayer());
        client.sendTCP(request);

        Log.debug("[CLIENT] JoinRequest sent");
    }

    /** Performs the send input operation for GameClient. */
    public void sendInput(InputState input) {
        if (client != null && client.isConnected()) {
            client.sendTCP(input);
        }
    }

    // Called once per tick from Gamepanel.update(), on the game thread.
    /** Performs the process pending join accepted operation for GameClient. */
    public void processPendingJoinAccepted() {
        JoinAccepted accepted;
        while ((accepted = pendingJoinAccepted.poll()) != null) {
            if (accepted.villageWorld != null) {
                try {
                    var settings = world.generation.WorldSettings.decode(accepted.villageWorld);
                    gp.installGeneration(settings,
                            world.building.BuildSystem.decodeNetworkBuildings(accepted.villageBuildings));
                } catch (IOException | RuntimeException invalid) {
                    main.Log.warn("[VILLAGES] Could not install host village. " + invalid.getMessage());
                    client.close();
                    continue;
                }
            }
            int assigned = accepted.assignedPlayerId;
            Player existingLocal = gp.players[gp.localPlayerIndex];
            gp.players[gp.localPlayerIndex] = null;
            gp.localPlayerIndex = assigned;
            existingLocal.playerId = assigned;
            gp.players[assigned] = existingLocal;
            joinComplete = true;
            gp.ui.addMessage("Joined as player " + assigned + ".", java.awt.Color.green);
        }
    }

    /** Applies the pending snapshots for GameClient. */
    public void applyPendingSnapshots() {
        if (!joinComplete) return;
        WorldSnapshot latest = null;
        WorldSnapshot next;
        while ((next = pendingSnapshots.poll()) != null) {
            latest = next; // only the newest matters for now — interpolation buffering is Step 5
        }
        if (latest != null) {
            applySnapshot(latest);
        }
    }

    private final java.util.Map<Boolean, java.util.ArrayList<object.OBJ_slimebolt>> boltsByArea =
            new java.util.HashMap<>();

    /** Applies the slime projectiles for GameClient. */
    private void applySlimeProjectiles(SlimeProjectileState[] states) {
        if (states == null) return;
        var replicatedSlimeBolts =
                boltsByArea.computeIfAbsent(
                        gp.quests.inDungeon(), key -> new java.util.ArrayList<>());
        while (replicatedSlimeBolts.size() > states.length) {
            var removed = replicatedSlimeBolts.removeLast();
            gp.projectileList.remove(removed);
        }
        for (int i = 0; i < states.length; i++) {
            SlimeProjectileState state = states[i];
            if (i == replicatedSlimeBolts.size())
                replicatedSlimeBolts.add(new object.OBJ_slimebolt(gp, state.hell));
            object.OBJ_slimebolt bolt = replicatedSlimeBolts.get(i);
            if (bolt.hell != state.hell) {
                gp.projectileList.remove(bolt);
                bolt = new object.OBJ_slimebolt(gp, state.hell);
                replicatedSlimeBolts.set(i, bolt);
            }
            bolt.replicaVelocityX = state.velocityX;
            bolt.replicaVelocityY = state.velocityY;
            bolt.networkReplica = true;
            bolt.alive = true;
            bolt.worldX = state.worldX;
            bolt.worldY = state.worldY;
            bolt.direction = state.direction;
            bolt.spriteNum = state.frame;
            if (!gp.projectileList.contains(bolt)) gp.projectileList.add(bolt);
        }
    }

    /** Applies the snapshot for GameClient. */
    private void applySnapshot(WorldSnapshot snapshot) {
        if (snapshot.generationSettings != null
                && !snapshot.generationSettings.equals(gp.generationSettingsJson()))
            gp.installGeneration(
                    world.generation.WorldSettings.decode(snapshot.generationSettings));
        gp.buildings.syncNetworkDoors(snapshot.villageDoors);
        gp.memorials.restore(snapshot.deathMemorials);
        gp.lighting.cycle.syncFromHost(snapshot.dayTime);
        gp.quests.applySnapshot(snapshot.quest);
        for (PlayerState ps : snapshot.players) {
            if (ps == null) continue;
            Player p = gp.players[ps.playerId];
            if (p == null) {
                p = new Player(gp, gp.keyH);
                p.playerId = ps.playerId;
                p.isLocal = (ps.playerId == gp.localPlayerIndex);
                gp.players[ps.playerId] = p;
            }

            if (p.inWell != ps.inWell
                    || InnInterior.contains(gp, p)
                            != (!ps.inWell
                                    && InnInterior.containsPosition(gp, ps.worldX, ps.worldY))) {
                p.resetForSceneTransition();
            }
            p.inWell = ps.inWell;
            p.resolve = ps.resolve;
            if (!p.isLocal || ps.ackTick >= p.shopChangedInputTick)
                p.merchantOpen = ps.merchantOpen;

            // Visual equipment must update for both the local player and remote players.
            boolean appearanceChanged = false;
            var face = ps.face();
            if (face.valid() && !face.equals(p.face)) {
                p.face = face;
                appearanceChanged = true;
            }
            if (p.hairStyle != ps.hairStyle || p.hairColor != ps.hairColor) {
                p.hairStyle = ps.hairStyle;
                p.hairColor = ps.hairColor;
                appearanceChanged = true;
            }
            if (ps.playerClass != null) p.applySyncedClass(ps.playerClass);
            if (ps.gender != null) p.gender = "female".equals(ps.gender) ? "female" : "male";
            p.craftingProgress.restore(ps.craftingLevel, ps.craftingXP, ps.craftingBonuses);
            p.craftingProgress.restoreLearned(ps.learnedRecipes);
            p.meleeMasteryXP = ps.meleeMasteryXP;
            p.magicMasteryXP = ps.magicMasteryXP;
            p.bowMasteryXP = ps.bowMasteryXP;
            if (ps.weaponType != null
                    && object.ItemRegistry.typeFor(p.currentWeapon) != ps.weaponType) {
                p.currentWeapon = object.ItemRegistry.create(ps.weaponType, gp);
                appearanceChanged = true;
            }
            if (ps.shieldType != null
                    && object.ItemRegistry.typeFor(p.currentShield) != ps.shieldType) {
                p.currentShield = object.ItemRegistry.create(ps.shieldType, gp);
                appearanceChanged = true;
            }
            service.ServiceCatalog.restoreRank(p.currentWeapon, ps.weaponEnhancement);
            service.ServiceCatalog.restoreRank(p.currentShield, ps.shieldEnhancement);
            if (ps.apparelTypes != null) {
                for (int i = 0; i < p.apparelSlots.length && i < ps.apparelTypes.length; i++) {
                    if (object.ItemRegistry.typeFor(p.apparelSlots[i]) != ps.apparelTypes[i]) {
                        p.apparelSlots[i] = object.ItemRegistry.create(ps.apparelTypes[i], gp);
                        appearanceChanged = true;
                    }
                    service.ServiceCatalog.restoreRank(p.apparelSlots[i],
                            save.CharacterState.rankAt(ps.apparelEnhancements, i));
                }
            }
            p.getAttack();
            p.getDefense();
            if (appearanceChanged) {
                p.migrateCosmeticHair();
                p.refreshWeaponAnimation();
            }

            if (p.usesMana()) {
                boolean activeArea = gp.quests.inDungeon();
                gp.quests.activateArea(p.inWell);
                boolean infused =
                        ps.effectTypes != null
                                && java.util.Arrays.asList(ps.effectTypes)
                                        .contains(entity.MageCombat.INFUSION);
                p.mage.syncPreparation(ps.staffCastingId, ps.staffShield, ps.crochetReady);
                p.mage.syncVisual(
                        ps.mageCastTicks,
                        ps.mageCastLength,
                        ps.mageHeading,
                        ps.arcaneCharge,
                        infused);
                gp.quests.activateArea(activeArea);
            }

            if (p.isPriest()) p.priest.syncVisual(ps.priestBeaconId);

            if (p.isLocal) {
                boolean activeArea = gp.quests.inDungeon();
                gp.quests.activateArea(p.inWell);
                p.reconcile(
                        ps.worldX,
                        ps.worldY,
                        ps.direction,
                        ps.HP,
                        ps.maxHP,
                        ps.MP,
                        ps.maxMP,
                        ps.isDead,
                        ps.ackTick);
                gp.quests.activateArea(activeArea);
                for (int i = 0; i < ps.inventoryTypes.length; i++) {
                    object.ItemType type = ps.inventoryTypes[i];
                    if (type == null) {
                        p.inventorySlots[i] = null;
                        continue;
                    }
                    Entity existing = p.inventorySlots[i];
                    if (existing == null || object.ItemRegistry.typeFor(existing) != type) {
                        p.inventorySlots[i] = object.ItemRegistry.create(type, gp);
                    }
                    if (p.inventorySlots[i] != null) {
                        p.inventorySlots[i].stackCount = ps.inventoryStackCounts[i];
                        service.ServiceCatalog.restoreRank(p.inventorySlots[i],
                                save.CharacterState.rankAt(ps.inventoryEnhancements, i));
                    }
                }

                p.level = ps.level;
                p.exp = ps.exp;
                p.nextLevelExp = ps.nextLevelExp;
                p.strength = ps.strength;
                p.dexterity = ps.dexterity;
                p.intelligence = ps.intelligence;
                p.vitality = ps.vitality;
                p.coin = ps.coin;
                p.rage = ps.rage;
                p.maxRage = ps.maxRage;
                p.arcaneCharge = ps.arcaneCharge;
                p.attack = p.getAttack();
                p.defense = p.getDefense();
                for (int i = 0;
                        i < p.skills.length
                                && (!p.isMage() || ps.staffPage == p.progression.staffPage)
                                && ps.skillCooldowns != null
                                && i < ps.skillCooldowns.length;
                        i++) {
                    if (p.skills[i] != null) {
                        p.skills[i].cooldownRemaining = ps.skillCooldowns[i];
                    }
                }
                p.applySyncedEffects(
                        ps.effectTypes, ps.effectDurations, ps.effectValues, ps.auraRgb);
                p.hotbar.restore(p, ps.hotbarTypes, ps.selectedHotbar);
            } else {
                int previousHP = p.HP;
                p.playerName = ps.playerName;
                p.worldX = ps.worldX;
                p.worldY = ps.worldY;
                p.direction = ps.direction;
                p.HP = ps.HP;
                p.maxHP = ps.maxHP;
                p.rage = ps.rage;
                p.maxRage = ps.maxRage;
                p.MP = ps.MP;
                p.maxMP = ps.maxMP;
                p.applyRemoteAnimation(ps.animState, ps.attacking);
                if (p.usesMana()) {
                    p.arcaneCharge = ps.arcaneCharge;
                    if ("attack".equals(ps.animState)) p.spriteNum = ps.mageFrame;
                }
                p.isDead = ps.isDead;
                p.applySyncedEffects(
                        ps.effectTypes, ps.effectDurations, ps.effectValues, ps.auraRgb);

                if (!p.isDead && ps.HP != previousHP) {
                    int delta = ps.HP - previousHP;
                    Color color = delta > 0 ? new Color(120, 220, 120) : Color.red;
                    gp.spawnFloatingText(p.worldX, p.worldY, (delta > 0 ? "+" : "") + delta, color);
                }
            }
            if (p.isPaladin()) {
                p.paladin.syncVisual(ps);
            }
            if (p.isBerserker()) {
                boolean activeArea = gp.quests.inDungeon();
                gp.quests.activateArea(p.inWell);
                p.berserker.syncVisual(
                        ps.berserkerAction,
                        ps.berserkerAge,
                        ps.berserkerSerial,
                        ps.berserkerHeading,
                        ps.berserkerWaveStopped);
                gp.quests.activateArea(activeArea);
            }
            if (p.isAssassin()) {
                boolean activeArea = gp.quests.inDungeon();
                gp.quests.activateArea(p.inWell);
                p.assassin.syncVisual(
                        ps.assassinAction,
                        ps.assassinAge,
                        ps.assassinHeading,
                        ps.assassinCrit,
                        ps.assassinCritHeading);
                gp.quests.activateArea(activeArea);
                if (!p.isLocal && ps.assassinAction != 0) p.spriteNum = ps.assassinFrame;
            }
            if (!p.isLocal && ps.attacking && p.usesMeleeSlash())
                p.sword.syncBasicPose(ps.basicSwordPose);
            if (ps.deathOwnerId != null) p.deathOwnerId = ps.deathOwnerId;
            p.deathMemorialId = ps.deathMemorialId;
            p.sword.syncPower(ps.powerslash);
            p.sword.syncSunder(ps.sundering);
            p.sword.thrust.sync(p, ps);
            p.sword.charge.sync(p, ps);
            p.sword.shout.sync(ps);
            p.sword.retaliationVisual.sync(ps);
            p.syncMeleeAttackFrame(ps.meleeFrame, ps.meleeFrameTicks);
            if (p.isRanger()) {
                boolean activeArea = gp.quests.inDungeon();
                gp.quests.activateArea(p.inWell);
                p.ranger.applyVisual(
                        ps.rangerMarkIndex,
                        ps.rangerMarkTicks,
                        ps.rangerDraw,
                        ps.rangerDeadeye,
                        ps.rangerHopAge,
                        ps.rangerRecovery,
                        ps.rangerHeading,
                        !p.isLocal);
                gp.quests.activateArea(activeArea);
                if (!p.isLocal && "attack".equals(ps.animState)) p.spriteNum = ps.rangerFrame;
            }
        }

        for (PlayerState ps : snapshot.players)
            if (ps != null) gp.players[ps.playerId].restoreSavedCombat(ps);
        applyArea(snapshot);
        if (snapshot.otherArea != null) {
            gp.quests.activateArea(snapshot.otherArea.inWellArea);
            applyArea(snapshot.otherArea);
        }
        if (gp.localPlayer() != null) gp.quests.activateArea(gp.localPlayer().inWell);
        gp.quests.ensureLocalIntro();
    }

    /** Applies the area for GameClient. */
    private void applyArea(WorldSnapshot snapshot) {
        for (int i = 0; i < snapshot.monsters.length; i++) {
            MonsterState ms = snapshot.monsters[i];
            if (ms == null || !ms.alive) {
                gp.monster[i] = null;
                continue;
            }
            if (gp.monster[i] == null
                    || (ms.monsterType != null
                            && MonsterType.of(gp.monster[i]) != ms.monsterType)) {
                gp.monster[i] =
                        (ms.monsterType != null)
                                ? ms.monsterType.create(gp)
                                : new MON_GreenSlime(gp);
                gp.monster[i].HP = ms.HP; // avoid a false "just got hit" trigger on first creation
            }

            var m = gp.monster[i];
            m.worldX = ms.worldX;
            m.worldY = ms.worldY;
            if (ms.HP < m.HP) {
                // The HP delta IS the hit signal — no separate "you got hit" event needed
                m.flashing = true;
                m.flashCounter = 0;
                m.hpBarOn = true;
                m.hpBarCounter = 0;
                boolean directHit = ms.hitSequence != m.hitSequence;
                Color accent =
                        directHit && ms.criticalHitRgb != 0 ? new Color(ms.criticalHitRgb) : null;
                entity.Particle.impact(m, directHit ? ms.hitDirection : null, accent);
                gp.spawnFloatingText(
                        m.worldX + gp.tileSize / 2,
                        m.worldY,
                        String.valueOf(m.HP - ms.HP),
                        new Color(255, 220, 80));
            }

            m.direction = ms.direction;
            m.HP = ms.HP;
            m.maxHP = ms.maxHP;
            Player local = gp.localPlayer();
            m.comboStacks =
                    local != null && local.isAssassin() && ms.assassinPairMask >= 0
                            ? (ms.assassinPairMask >> local.playerId) & 1
                            : ms.comboStacks;
            m.hitSequence = ms.hitSequence;
            m.dying = ms.dying;
            m.syncStaffMarks(ms.staffMarks);
            m.syncRangerPin(ms.rangerPinned);
            m.syncAssassinBleed(ms.assassinBleeding);
            m.syncBerserkerSunder(ms.berserkerSundered);
            m.syncChallengeMark(ms.paladinChallenged);

            if (ms.isBoss && m instanceof MON_SlimeBoss boss) {
                boss.syncCharge(ms.chargeX, ms.chargeY);
                boss.bossState = ms.bossState;
                boss.bossStateTimer = ms.bossStateTimer;
                boss.lastAttackWasSlam = ms.lastAttackWasSlam;
            }
            if (m instanceof monster.SlimeActor slime) slime.restoreSlime(ms, false);
            if (m instanceof monster.MON_Skeleton skeleton) skeleton.syncVisual(ms);
        }

        applySlimeProjectiles(snapshot.slimeProjectiles);
        applyRangerEffects(snapshot.rangerEffects);
        applyMageEffects(snapshot.mageEffects);
        if (snapshot.staffVisuals != null) {
            var previous = new java.util.HashMap<Integer, entity.StaffSpell>();
            for (var e : gp.projectileList)
                if (e instanceof entity.StaffSpell spell) previous.put(spell.visualId(), spell);
            for (var state : snapshot.staffVisuals) {
                var spell = previous.remove(state.id);
                if (spell == null) gp.projectileList.add(new entity.StaffSpell(gp, state));
                else spell.sync(state);
            }
            if (!previous.isEmpty()) gp.projectileList.removeAll(previous.values());
        }

        for (int i = 0; i < snapshot.objects.length; i++) {
            net.ObjectState os = snapshot.objects[i];
            if (os == null) {
                gp.obj[i] = null;
                continue;
            }
            if (gp.obj[i] == null || object.ItemRegistry.typeFor(gp.obj[i]) != os.type) {
                gp.obj[i] = object.ItemRegistry.create(os.type, gp);
            }
            if (gp.obj[i] != null) {
                gp.obj[i].worldX = os.worldX;
                gp.obj[i].worldY = os.worldY;
                gp.obj[i].stackCount = os.stackCount;
                service.ServiceCatalog.restoreRank(gp.obj[i], os.enhancementRank);
                world.GroundLoot.restore(gp.obj[i], os);
            }
        }

        for (int i = 0; i < snapshot.npcs.length; i++) {
            net.NpcState ns = snapshot.npcs[i];
            if (ns == null || gp.npc[i] == null) continue;
            gp.npc[i].worldX = ns.worldX;
            gp.npc[i].worldY = ns.worldY;
            gp.npc[i].direction = ns.direction;
        }

        if (snapshot.sceneryState != null) {
            int expected = 0;
            for (WorldObject o : gp.worldObjects) {
                if (o.hasState()) expected++;
            }
            if (expected == snapshot.sceneryState.length) {
                int i = 0;
                for (WorldObject o : gp.worldObjects) {
                    if (o.hasState()) o.state = snapshot.sceneryState[i++];
                }
            } else if (!warnedSceneryMismatch) {
                warnedSceneryMismatch = true;
                Log.warn(
                        "[CLIENT] scenery mismatch: host has "
                                + snapshot.sceneryState.length
                                + " stateful objects, this client has "
                                + expected
                                + ". Use the same maps/ files.");
            }
        }
    }

    /** Applies the ranger effects for GameClient. */
    private void applyRangerEffects(RangerEffectState[] states) {
        if (states == null) return;
        var byId = new java.util.HashMap<Integer, RangerEffect>();
        for (var projectile : gp.projectileList) {
            if (projectile instanceof RangerEffect effect && effect.isReplica())
                byId.put(effect.id(), effect);
        }
        for (RangerEffectState state : states) {
            RangerEffect existing = byId.remove(state.id);
            if (existing == null) gp.projectileList.add(RangerEffect.replica(gp, state));
            else existing.syncReplica(state);
        }
        if (!byId.isEmpty()) gp.projectileList.removeAll(byId.values());
    }

    /** Applies the mage effects for GameClient. */
    private void applyMageEffects(MageEffectState[] states) {
        if (states == null) return;
        var byId = new java.util.HashMap<Integer, MageEffect>();
        for (var projectile : gp.projectileList) {
            if (projectile instanceof MageEffect effect && effect.isReplica())
                byId.put(effect.id(), effect);
        }
        for (MageEffectState state : states) {
            MageEffect existing = byId.remove(state.id);
            if (existing == null) gp.projectileList.add(MageEffect.replica(gp, state));
            else existing.syncReplica(state);
        }
        if (!byId.isEmpty()) gp.projectileList.removeAll(byId.values());
    }

    /** Applies the pending events for GameClient. */
    public void applyPendingEvents() {
        GameEvent event;
        while ((event = pendingEvents.poll()) != null) {
            gp.applyGameEventLocally(event.playerId, event.type, event.message, event.personalText);
        }
    }

    /** Performs the send event operation for GameClient. */
    public void sendEvent(GameEvent event) {
        if (client != null && client.isConnected()) {
            client.sendTCP(event);
        }
    }

    /** Performs the send inventory action operation for GameClient. */
    public void sendInventoryAction(net.InventoryAction action) {
        if (client != null && client.isConnected()) {
            client.sendTCP(action);
        }
    }

    /** Returns the current host lost value. */
    public boolean pollHostLost() {
        return hostLost;
    }

    /** Performs the disconnect operation for GameClient. */
    public void disconnect() {
        if (client != null) {
            client.stop();
        }
    }
}
