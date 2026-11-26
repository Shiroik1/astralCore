package entity;

import art.CharacterArt;
import art.CharacterOutfit;
import building.BuildingLayout.Cell;
import main.Gamepanel;
import world.ResidentProfiles;

import java.awt.Graphics2D;
import java.util.*;

import static world.ResidentProfiles.Activity;

public final class VillageResident extends Entity {
    public record Assignment(String buildingId, Cell cell, String facing, String furnitureId) {}

    public final String settlementId, role, personality, appearance;
    public final Assignment home, work;
    public final int scheduleOffset;
    public int meetings;
    public long recoverAt;
    public Activity activity = Activity.IDLE;
    public int blockedSteps;
    public long nextThreat;
    public Cell destination;
    public final Deque<java.awt.Point> route = new ArrayDeque<>();
    public long routineSlot = Long.MIN_VALUE, routeRevision = -1, nextRoute;
    public Monster threat;
    public boolean awake, visible;

    private static final Map<String, Map<String, SpriteAnimation>> CIVILIAN_FRAMES = new HashMap<>();
    private boolean spritePixelMode;

    public VillageResident(Gamepanel gp, String id, String settlementId, String name, String role,
                           String personality, String appearance, Assignment home, Assignment work, int offset) {
        super(gp);
        this.npcId = id;
        this.name = name;
        this.settlementId = settlementId;
        this.role = role;
        this.personality = personality;
        this.appearance = appearance;
        this.home = home;
        this.work = work;
        this.scheduleOffset = offset;
        this.type = type_npc;
        solidArea.setBounds(12, 12, 24, 24);
        HP = maxHP = 40;
        place(home.cell());
        nextThreat = gp.currentTick + Math.floorMod(id.hashCode(), 30);
    }

    public void place(Cell point) {
        worldX = point.col() * gp.tileSize;
        worldY = point.row() * gp.tileSize;
    }

    public boolean arrived() {
        return destination != null && worldX == destination.col() * gp.tileSize
                && worldY == destination.row() * gp.tileSize;
    }

    public void prepareSprites() {
        if (!sprites.isEmpty() && spritePixelMode == CharacterSprites.pixelMode) return;
        var profile = ResidentProfiles.DATA.appearance(appearance);
        spritePixelMode = CharacterSprites.pixelMode;
        String key = appearance + "/" + CharacterSprites.pixelMode;
        sprites = CIVILIAN_FRAMES.computeIfAbsent(key, id -> {
            var base = CharacterOutfit.themed(profile.theme(), profile.gender().equals("female"));
            var look = new CharacterArt.Look();
            look.skin = profile.skin();
            look.face = profile.face();
            look.outfit = art.Hairstyles.outfit(new CharacterOutfit(null, profile.torso(), base.pants(),
                    base.boots(), null, null, base.details()), profile.hairStyle(), profile.hairColor());
            if ("zawgyi_travel".equals(appearance)) {
                var caster = CharacterOutfit.themed(CharacterOutfit.Theme.CASTER, false);
                look.skin = new java.awt.Color(0xEAC9AB);
                look.outfit = art.Hairstyles.outfit(new CharacterOutfit(null,
                        new java.awt.Color(0xA23D4F), caster.pants(), caster.boots(),
                        new java.awt.Color(0xDEB962), new java.awt.Color(0xB64550), caster.details()), 0, 18);
                look.weapon = art.WeaponArt.Kind.HEARTHCROWN_STAFF;
                look.closedSmile = true;
            }
            var frames = new HashMap<String, SpriteAnimation>();
            CharacterSprites.buildLocomotion(frames, look);
            return frames;
        });
    }

    public void animate(boolean walking) {
        moving = walking;
        String next = walking ? "run" : "idle";
        if (!animState.equals(next)) {
            animState = next;
            spriteNum = 1;
            spriteCounter = 0;
        }
        if (activity != Activity.SLEEPING) updateAnimation();
        else spriteNum = 1;
    }

    @Override public void draw(Graphics2D g) {
        if (!visible) return;
        prepareSprites();
        super.draw(g);
    }

    @Override protected float spriteFootFraction() { return CharacterSprites.FOOT_FRAC; }
}
