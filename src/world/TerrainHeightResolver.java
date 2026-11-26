package world;

import entity.Entity;
import entity.Player;

import main.Gamepanel;

/** Rendering projection and bounded camera; no entity or collision coordinate is rewritten. */
public final class TerrainHeightResolver {
    /** Prevents instantiation of this utility class. */
    private TerrainHeightResolver() {}

    /** Evaluates the active condition for TerrainHeightResolver. */
    public static boolean active(Gamepanel gp) {
        return gp.generatedWorld != null
                && gp.generatedWorld.heights() != null
                && (gp.quests == null || !gp.quests.inDungeon());
    }

    /** Resolves the lift result used by TerrainHeightResolver. */
    public static int lift(Gamepanel gp, Entity e) {
        if (e instanceof CliffLayer || gp.tileM == null || gp.quests != null && gp.quests.inDungeon()) return 0;
        var heights = gp.tileM.physicalHeights();
        if (heights == null) return 0;
        if (e.groundElevation >= 0) return e.groundElevation * (gp.tileSize / 2);
        int x =
                e instanceof WorldObject o
                        ? o.col
                        : Math.floorDiv(
                                e.worldX + e.solidArea.x + e.solidArea.width / 2, gp.tileSize);
        int y =
                e instanceof WorldObject o
                        ? o.row
                        : Math.floorDiv(
                                e.worldY + e.solidArea.y + e.solidArea.height - 1, gp.tileSize);
        int size=gp.tileSize, lift=heights.at(x,y)*(size/2);
        var stair=heights.stair(x,y);
        if(stair==null)return lift;
        int footX=e.worldX+e.solidArea.x+e.solidArea.width/2;
        int footY=e.worldY+e.solidArea.y+e.solidArea.height-1;
        int progress=stair.dx!=0?Math.floorMod(footX,size):Math.floorMod(footY,size);
        if(stair.dx+stair.dy<0)progress=size-progress;
        return lift+progress*(size/2)/size;
    }

    /** Resolves the camera origin result used by TerrainHeightResolver. */
    public static int cameraOrigin(int position, int center, int worldPixels, int viewportPixels) {
        return Math.max(0, Math.min(Math.max(0, worldPixels - viewportPixels), position - center));
    }

    /** Updates the cameras for TerrainHeightResolver. */
    public static void updateCameras(Gamepanel gp) {
        for (Player p : gp.players)
            if (p != null) {
                int centerX = gp.screenWidth / 2 - gp.tileSize / 2,
                        centerY = gp.screenHeight / 2 - gp.tileSize / 2;
                if (gp.generatedWorld == null && !gp.arena.training
                        || p.inWell
                        || gp.quests != null && gp.quests.inDungeon()) {
                    p.screenX = centerX;
                    p.screenY = centerY;
                    continue;
                }
                int width = gp.maxWorldCol * gp.tileSize, height = gp.maxWorldRow * gp.tileSize;
                int left = cameraOrigin(p.worldX, centerX, width, gp.screenWidth);
                int top = cameraOrigin(p.worldY, centerY, height, gp.screenHeight);
                p.screenX = p.worldX - left;
                p.screenY = p.worldY - top;
            }
    }
}
