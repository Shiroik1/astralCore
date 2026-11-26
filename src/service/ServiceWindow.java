package service;

import main.Gamepanel;
import main.WindowStyle;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.ArrayList;

final class ServiceWindow {
    private static final int WIDTH = 800, HEIGHT = 450, PAGE = 6, ROW_HEIGHT = 43;
    private static final Color INK = new Color(232, 229, 214);
    private static final Color GOLD = new Color(238, 204, 137);
    private final Gamepanel gp;
    private final VillageServices services;
    private int selected, first, quantity;
    private boolean enterHeld;

    ServiceWindow(Gamepanel gp, VillageServices services) {
        this.gp = gp;
        this.services = services;
        reset();
    }

    void reset() {
        selected = first = 0;
        quantity = 1;
    }

    private int x() { return (gp.screenWidth - WIDTH) / 2; }
    private int y() { return (gp.screenHeight - HEIGHT) / 2; }
    private Rectangle box(int dx, int dy, int width, int height) {
        return new Rectangle(x() + dx, y() + dy, width, height);
    }
    private Rectangle row(int index) { return box(24, 105 + ROW_HEIGHT * index, 302, 38); }
    private Rectangle back() { return box(650, 18, 126, 32); }
    private Rectangle minus() { return box(352, 312, 39, 32); }
    private Rectangle plus() { return box(459, 312, 39, 32); }
    private Rectangle maximum() { return box(508, 312, 64, 32); }
    private Rectangle confirm() { return box(634, 350, 142, 38); }
    private Rectangle previous() { return box(24, 373, 67, 29); }
    private Rectangle next() { return box(259, 373, 67, 29); }
    private Rectangle buyTab() { return box(24, 72, 75, 27); }
    private Rectangle sellTab() { return box(108, 72, 75, 27); }
    private boolean main() { return services.menu() == VillageServices.Menu.SERVICES; }

    private VillageServices.Row current() {
        var rows = services.rows();
        if (rows.isEmpty()) return null;
        selected = Math.clamp(selected, 0, rows.size() - 1);
        first = Math.min(first, selected);
        if (selected >= first + PAGE) first = selected - PAGE + 1;
        return rows.get(selected);
    }

    private void choose(int index) {
        selected = index;
        quantity = 1;
        current();
    }

    private void changeQuantity(int delta) {
        var row = current();
        if (row != null) quantity = Math.clamp(quantity + delta, 1, Math.max(1, row.limit()));
    }

    private void maxQuantity() {
        var row = current();
        if (row != null) quantity = Math.max(1, row.limit());
    }

    private void confirmSelection() {
        var row = current();
        if (row != null) services.act(selected, Math.min(quantity, Math.max(1, row.limit())));
    }

    void key(int code) {
        switch (code) {
            case KeyEvent.VK_ESCAPE -> services.close();
            case KeyEvent.VK_BACK_SPACE -> services.back();
            case KeyEvent.VK_UP -> choose(selected - 1);
            case KeyEvent.VK_DOWN -> choose(selected + 1);
            case KeyEvent.VK_PAGE_UP -> choose(selected - PAGE);
            case KeyEvent.VK_PAGE_DOWN -> choose(selected + PAGE);
            case KeyEvent.VK_LEFT, KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT -> changeQuantity(-1);
            case KeyEvent.VK_RIGHT, KeyEvent.VK_EQUALS, KeyEvent.VK_ADD -> changeQuantity(1);
            case KeyEvent.VK_M -> maxQuantity();
            case KeyEvent.VK_TAB -> {
                if (services.shopTabs()) services.select(services.menu() == VillageServices.Menu.BUY
                        ? VillageServices.Menu.SELL : VillageServices.Menu.BUY);
            }
            case KeyEvent.VK_ENTER -> {
                if (!enterHeld) {
                    enterHeld = true;
                    confirmSelection();
                }
            }
        }
    }

    void releaseKey(int code) {
        if (code == KeyEvent.VK_ENTER) enterHeld = false;
    }

    void click(int x, int y, boolean clicked) {
        if (!clicked) return;
        if (back().contains(x, y)) services.back();
        else if (services.shopTabs() && buyTab().contains(x, y)) services.select(VillageServices.Menu.BUY);
        else if (services.shopTabs() && sellTab().contains(x, y)) services.select(VillageServices.Menu.SELL);
        else if (previous().contains(x, y) && first > 0) choose(first - PAGE);
        else if (next().contains(x, y) && first + PAGE < services.rows().size()) choose(first + PAGE);
        else if (confirm().contains(x, y) && !main()) confirmSelection();
        else if (minus().contains(x, y)) changeQuantity(-1);
        else if (plus().contains(x, y)) changeQuantity(1);
        else if (maximum().contains(x, y)) maxQuantity();
        else {
            int count = Math.min(PAGE, services.rows().size() - first);
            for (int i = 0; i < count; i++) {
                if (!row(i).contains(x, y)) continue;
                choose(first + i);
                if (main()) confirmSelection();
                return;
            }
        }
    }

    void draw(Graphics2D original, Font font) {
        var g = (Graphics2D) original.create();
        try {
            if (services.sleeping()) {
                int fade = services.fade();
                int alpha = (int) (255 * Math.max(0, 1 - Math.abs(fade - VillageServices.FADE_TICKS) / (double) VillageServices.FADE_TICKS));
                g.setColor(new Color(0, 0, 0, alpha));
                g.fillRect(0, 0, gp.screenWidth, gp.screenHeight);
                return;
            }
            drawWindow(g, font);
        } finally {
            g.dispose();
        }
    }

    private void drawWindow(Graphics2D g, Font font) {
        WindowStyle.draw(g, x(), y(), WIDTH, HEIGHT);
        g.setFont(font.deriveFont(Font.BOLD, 21f));
        line(g, services.title(), 24, 40, GOLD);
        g.setFont(font.deriveFont(14f));
        line(g, services.occupation(), 24, 65, INK);
        line(g, "Coins  " + services.coins(), 480, 40, GOLD);
        button(g, back(), main() ? "Close [Esc]" : "Back", true);
        if (services.shopTabs()) {
            button(g, buyTab(), "Buy", services.menu() == VillageServices.Menu.BUY);
            button(g, sellTab(), "Sell", services.menu() == VillageServices.Menu.SELL);
        } else line(g, section(), 24, 94, GOLD);

        VillageServices.Row chosen = current();
        VillageServices.Row hovered = null;
        int mx = gp.mouseH.getScaledX(), my = gp.mouseH.getScaledY();
        var rows = services.rows();
        for (int i = 0; i < PAGE && first + i < rows.size(); i++) {
            var offer = rows.get(first + i);
            Rectangle r = row(i);
            WindowStyle.draw(g, r.x, r.y, r.width, r.height);
            if (first + i == selected) {
                g.setColor(GOLD);
                g.drawRoundRect(r.x, r.y, r.width, r.height, 8, 8);
            }
            if (offer.item() != null)
                g.drawImage(offer.item().down1, r.x + 5, r.y + 3, 32, 32, null);
            g.setColor(offer.limit() > 0 ? INK : Color.GRAY);
            g.drawString(offer.label(), r.x + (offer.item() == null ? 11 : 43), r.y + 24);
            if (r.contains(mx, my)) hovered = offer;
        }
        if (first > 0) button(g, previous(), "Prev", true);
        if (first + PAGE < rows.size()) button(g, next(), "Next", true);
        if (chosen != null && !main()) drawDetails(g, chosen);
        else if (chosen == null) line(g, "No eligible items.", 352, 135, INK);
        line(g, services.message(), 24, 429, GOLD);
        if (hovered != null && hovered.item() != null) {
            var details = new ArrayList<String>();
            details.add(hovered.label());
            if (hovered.item().description != null)
                for (String line : hovered.item().description.split("\\n"))
                    if (!line.isBlank() && !line.startsWith("(")) details.add(line);
            if (hovered.price() > 0) details.add(hovered.price() + " coins");
            gp.merchant.tooltip(g, details, mx + 16, my + 16);
        }
    }

    private void drawDetails(Graphics2D g, VillageServices.Row chosen) {
        line(g, chosen.label(), 352, 120, GOLD);
        int baseline = 151;
        for (String detail : chosen.details()) {
            line(g, detail, 352, baseline, INK);
            baseline += 23;
        }
        int count = Math.min(quantity, Math.max(1, chosen.limit()));
        if (services.menu() == VillageServices.Menu.BUY || services.menu() == VillageServices.Menu.SELL) {
            button(g, minus(), "−", count > 1);
            line(g, Integer.toString(count), 409, 333, INK);
            button(g, plus(), "+", count < chosen.limit());
            button(g, maximum(), "Max", chosen.limit() > 0);
        }
        if (chosen.price() > 0) line(g, "Total  " + (long) count * chosen.price() + " coins", 352, 375, GOLD);
        button(g, confirm(), action(), chosen.limit() >= 1);
    }

    private String section() {
        return switch (services.menu()) {
            case SERVICES -> "Services";
            case BUY -> "Buy";
            case SELL -> "Sell";
            case ROOM -> "Accommodation";
            case UPGRADE -> "Equipment enhancement";
            case COMMISSION -> "Blacksmith commissions";
            case RECIPES -> "Crafting recipes";
        };
    }

    private String action() {
        return switch (services.menu()) {
            case ROOM -> services.restAction();
            case COMMISSION -> "Commission";
            case RECIPES -> "Learn";
            case UPGRADE -> "Upgrade";
            case SELL -> "Sell";
            default -> "Buy";
        };
    }

    private void button(Graphics2D g, Rectangle r, String text, boolean enabled) {
        WindowStyle.draw(g, r.x, r.y, r.width, r.height);
        g.setColor(enabled ? INK : Color.GRAY);
        g.drawString(text, r.x + (r.width - g.getFontMetrics().stringWidth(text)) / 2,
                r.y + (r.height + 10) / 2);
    }

    private void line(Graphics2D g, String text, int dx, int dy, Color color) {
        g.setColor(color);
        g.drawString(text, x() + dx, y() + dy);
    }
}
