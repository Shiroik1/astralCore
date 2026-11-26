package world.generation;

import main.Gamepanel;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.util.Locale;

import static world.generation.SettlementInstance.Bounds;

/** Developer-only view of the cached plans and final terrain accessibility. */
public final class SettlementDebugOverlay {
    private static final Color FOOTPRINT = Color.YELLOW;
    private static final Color BUFFER = new Color(110, 230, 140);
    private static final Color CORRIDOR = new Color(100, 175, 255);
    private static final Color PANEL = new Color(24, 31, 33, 220);
    private static final Color BUILDING = new Color(105, 245, 155);
    private static final Color PLOT = new Color(255, 170, 65);
    private static final Color PLAZA = new Color(238, 232, 200);
    private static final Color ANCHOR = new Color(221, 130, 255);
    private static final Color ROAD = new Color(50, 135, 255, 105);
    private static final Color GATE = new Color(115, 245, 238);
    private static final BasicStroke OUTLINE = new BasicStroke(2);
    private static final Font FONT = new Font(Font.MONOSPACED, Font.PLAIN, 12);
    private static boolean enabled = Boolean.getBoolean("astral.settlement.debug");

    private SettlementDebugOverlay() {}

    public static String command(Gamepanel gp, String mode) {
        switch (mode) {
            case "on" -> enabled = true;
            case "off" -> enabled = false;
            case "toggle" -> enabled = !enabled;
            case "status" -> { }
            default -> throw new IllegalArgumentException("Use /settlements [on|off|status]");
        }
        String diagnostic = gp.generatedWorld == null ? "Authored world"
                : gp.generatedWorld.settlements().diagnostic();
        if (mode.equals("status") && gp.generatedWorld != null) {
            var starter = gp.generatedWorld.settlements().getStarterSettlement();
            if (starter != null) diagnostic += " · " + gp.generatedWorld.villageDiagnostic(starter.id())
                    + " · " + gp.villageDefense.diagnostic(starter)
                    + " · " + gp.villageResidents.diagnostic(starter.id());
        }
        return "Settlement overlay " + (enabled ? "on" : "off") + " · " + diagnostic;
    }

    public static void draw(Gamepanel gp, Graphics2D original) {
        if (!enabled || !Boolean.getBoolean("astral.dev") || gp.arena.training
                || !world.TerrainHeightResolver.active(gp)) return;
        var player = gp.localPlayer();
        if (player == null) return;
        int tile = gp.tileSize;
        int cameraX = player.worldX - player.screenX, cameraY = player.worldY - player.screenY;
        int left = Math.floorDiv(cameraX, tile), top = Math.floorDiv(cameraY, tile);
        int right = Math.floorDiv(cameraX + gp.screenWidth - 1, tile);
        int bottom = Math.floorDiv(cameraY + gp.screenHeight - 1, tile);
        var manager = gp.generatedWorld.settlements();
        var visible = manager.intersecting(new Bounds(left, top, right - left + 1, bottom - top + 1));
        var g = (Graphics2D) original.create();
        g.setStroke(OUTLINE);
        g.setFont(FONT);
        gp.travelers.drawDebug(g, cameraX, cameraY);
        if (visible.isEmpty()) { g.dispose(); return; }
        gp.villageDefense.drawDebug(g, cameraX, cameraY, visible);
        gp.villageResidents.drawDebug(g, cameraX, cameraY, visible);
        var occupiedSettlement = gp.villageDefense.containing(player);
        if (occupiedSettlement != null) {
            drawServices(g, gp.villageServices.diagnostics(occupiedSettlement.id()), 94);
            if (gp.quests.bounties.enabled())
                drawServices(g, gp.quests.bounties.debug(occupiedSettlement.id()), gp.screenHeight - 166);
        }
        for (var settlement : visible) {
            outline(g, settlement.buffer(), BUFFER, tile, cameraX, cameraY);
            var footprint = settlement.footprint();
            outline(g, footprint, FOOTPRINT, tile, cameraX, cameraY);
            var entrance = settlement.entrance();
            outline(g, entrance.corridor(), CORRIDOR, tile, cameraX, cameraY);
            var village = gp.generatedWorld.village(settlement.id());
            if (village != null) drawVillage(g, village, tile, cameraX, cameraY);
            int cx = footprint.col() * tile + footprint.width() * tile / 2 - cameraX;
            int cy = footprint.row() * tile + footprint.height() * tile / 2 - cameraY;
            g.setColor(FOOTPRINT);
            g.drawOval(cx - 5, cy - 5, 10, 10);
            g.drawString(settlement.id() + "   " + settlement.name(), cx + 12, cy + 4);

            int ex = entrance.col() * tile + tile / 2 - cameraX;
            int ey = entrance.row() * tile + tile / 2 - cameraY;
            int dx = entrance.facing().dx, dy = entrance.facing().dy;
            int ax = ex + dx * tile, ay = ey + dy * tile;
            g.setColor(CORRIDOR);
            g.drawLine(ex, ey, ax, ay);
            g.drawLine(ax, ay, ax - 8 * dx + 5 * dy, ay - 8 * dy - 5 * dx);
            g.drawLine(ax, ay, ax - 8 * dx - 5 * dy, ay - 8 * dy + 5 * dx);
        }
        var selected = visible.getFirst();
        var entrance = selected.entrance();
        var footprint = selected.footprint();
        var heights = gp.generatedWorld.heights();
        boolean reachable = heights.reachable(entrance.connectionCol(), entrance.connectionRow())
                && heights.reachable(entrance.col(), entrance.row())
                && heights.reachable(footprint.col() + footprint.width() / 2,
                        footprint.row() + footprint.height() / 2);
        int panelTop = gp.screenHeight / 3;
        g.setColor(PANEL);
        g.fillRoundRect(12, panelTop, 390, 96, 10, 10);
        g.setColor(FOOTPRINT);
        g.drawString(selected.id() + "   " + selected.name(), 22, panelTop + 18);
        g.setColor(Color.WHITE);
        g.drawString(selected.theme().name().replace('_', ' ') + "   " + selected.type(), 22, panelTop + 34);
        g.drawString(footprint.width() + " × " + footprint.height() + "   elevation " + selected.elevation()
                + "   starter " + (selected.starter() ? "yes" : "no"), 22, panelTop + 50);
        g.drawString(entrance.facing().name().toLowerCase(Locale.ROOT) + " entrance (" + entrance.width()
                + " tiles)   spawn reachable " + (reachable ? "yes" : "no"), 22, panelTop + 66);
        var village = gp.generatedWorld.village(selected.id());
        g.setColor(village == null ? new Color(255, 125, 104) : BUILDING);
        g.drawString(village == null ? "Village layout unavailable. See /settlements status."
                : "Initial layout validated · " + village.buildings().size() + " buildings",
                22, panelTop + 82);
        g.dispose();
    }

    private static void drawServices(Graphics2D g, String text, int top) {
        if (text.isBlank()) return;
        var lines = text.strip().split("\n");
        int width = 0;
        for (String line : lines) width = Math.max(width, g.getFontMetrics().stringWidth(line));
        g.setColor(PANEL);
        g.fillRoundRect(10, top, Math.min(width + 20, 1050), 16 * lines.length + 10, 8, 8);
        g.setColor(Color.WHITE);
        var oldClip = g.getClip();
        g.clipRect(10, top, Math.min(width + 20, 1050), 16 * lines.length + 10);
        for (int i = 0; i < lines.length; i++) g.drawString(lines[i], 20, top + 17 + i * 16);
        g.setClip(oldClip);
    }

    private static void drawVillage(Graphics2D g, VillageLayout village, int tile, int cameraX, int cameraY) {
        g.setColor(ROAD);
        for (var road : village.roads())
            g.fillRect(road.col() * tile - cameraX, road.row() * tile - cameraY, tile, tile);
        outline(g, village.plaza(), PLAZA, tile, cameraX, cameraY);
        for (var building : village.buildings()) {
            outline(g, building.bounds(), BUILDING, tile, cameraX, cameraY);
            g.drawString(building.role() + " · " + building.blueprintId(),
                    building.bounds().col() * tile - cameraX + 5,
                    building.bounds().row() * tile - cameraY + 16);
            marker(g, building.door(), BUILDING, tile, cameraX, cameraY);
        }
        for (var plot : village.plots())
            if (!plot.occupied()) {
                outline(g, plot.bounds(), PLOT, tile, cameraX, cameraY);
                g.drawString(plot.role().name().replace('_', ' '),
                        plot.bounds().col() * tile - cameraX + 5,
                        plot.bounds().row() * tile - cameraY + 16);
            }
        for (var anchor : village.anchors()) marker(g, anchor.cell(), ANCHOR, tile, cameraX, cameraY);
        outline(g, new Bounds(village.gate().col(), village.gate().row(),
                village.verticalGate() ? 1 : 2, village.verticalGate() ? 2 : 1), GATE, tile, cameraX, cameraY);
    }

    private static void marker(Graphics2D g, building.BuildingLayout.Cell cell, Color color,
                               int tile, int cameraX, int cameraY) {
        g.setColor(color);
        int x = cell.col() * tile + tile / 2 - cameraX, y = cell.row() * tile + tile / 2 - cameraY;
        g.fillOval(x - 4, y - 4, 8, 8);
    }

    private static void outline(Graphics2D g, Bounds bounds, Color color, int tile, int cameraX, int cameraY) {
        g.setColor(color);
        g.drawRect(bounds.col() * tile - cameraX, bounds.row() * tile - cameraY,
                bounds.width() * tile, bounds.height() * tile);
    }
}
