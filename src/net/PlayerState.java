package net;

import object.ItemType;

public class PlayerState {
    public String deathOwnerId, deathMemorialId, carriedItemState;
    public object.ItemType[] hotbarTypes = new object.ItemType[10];
    public int selectedHotbar;
    public int craftingLevel = 1, craftingXP, meleeMasteryXP, magicMasteryXP, bowMasteryXP;
    public String[] craftingBonuses = new String[0];
    public String[] learnedRecipes;
    public int weaponEnhancement, shieldEnhancement;
    public int[] apparelEnhancements, inventoryEnhancements;
    public boolean merchantOpen;
    public boolean inWell;
    public int resolve;
    public int playerId;
    public String playerName;
    public int worldX, worldY;
    public String direction;
    public int HP, maxHP, MP, maxMP;
    public String animState;
    public boolean attacking;
    public long ackTick; // the sender's last input tick this position reflects
    public ItemType[] inventoryTypes;
    public int[] inventoryStackCounts;
    public ItemType weaponType;
    public ItemType shieldType;
    public ItemType[] apparelTypes;
    public boolean isDead;
    public String playerClass;
    public String gender;
    public int hairStyle = -1, hairColor = -1;
    public int eyes, eyeColor, mustache, mustacheColor, beard, beardColor;

    public art.FaceArt face() {
        return new art.FaceArt(eyes, eyeColor, mustache, mustacheColor, beard, beardColor);
    }

    public void setFace(art.FaceArt face) {
        eyes = face.eyes();
        eyeColor = face.eyeColor();
        mustache = face.mustache();
        mustacheColor = face.mustacheColor();
        beard = face.beard();
        beardColor = face.beardColor();
    }

    public int level, exp, nextLevelExp;
    public int strength, dexterity, intelligence, vitality;
    public int coin;
    public int rage, maxRage;
    public int arcaneCharge;
    public int meleeFrame = 1, meleeFrameTicks;
    public int basicSwordPose = -1;
    public int retaliationSerial;
    public double retaliationTime;
    public boolean shoutActive, shoutReleased;
    public int shoutSkill;
    public double shoutElapsed, shoutRingAge, shoutX, shoutY;
    public boolean sundering;
    public boolean powerslash;
    public int chargePhase;
    public double chargeElapsed, chargeHeading, chargeDuration;
    public int bullPhase;
    public double bullElapsed, bullCharge, bullHeading;
    public int paladinMove, paladinAge, paladinGuard, paladinBlock, paladinLinkId = -1;
    public int paladinWallX,
            paladinWallY,
            paladinWallTicks,
            paladinWallCharges,
            paladinWallFlash,
            paladinWallPanel;
    public double paladinHeading, paladinWallHeading;
    public int berserkerAction, berserkerAge, berserkerSerial;
    public double berserkerHeading;
    public boolean berserkerWaveStopped;
    public int staffCastingId = -1, staffShield, staffPage;
    public boolean crochetReady;
    public boolean mageKit;
    public int priestBeaconId = -1;
    public int mageCastTicks, mageCastLength, mageFrame = 1;
    public double mageHeading;
    public int rangerFrame = 1,
            rangerMarkIndex = -1,
            rangerMarkTicks,
            rangerDraw = -1,
            rangerDeadeye,
            rangerHopAge,
            rangerRecovery;
    public double rangerHeading;
    public boolean assassinKit;
    public int assassinAction, assassinAge, assassinFrame = 1, assassinCrit;
    public double assassinHeading, assassinCritHeading;

    // host-owned combat state, mirrored to clients
    public int[] skillCooldowns;
    public String[] effectTypes;
    public int[] effectDurations;
    public int[] effectValues;
    public int auraRgb = -1; // -1 = no aura
    public int auraTicks;
    public int[] effectIntervals, effectCounters;
    public boolean powerStrikePending, rendPending, armorBreakPending;
    public int powerStrikeBonus;
}
