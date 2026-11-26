package quest;

import main.Gamepanel;
import main.WindowStyle;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.List;

import static quest.BountyGuild.Page;
import static quest.BountyGuild.State;

final class BountyWindow {
    private static final int WIDTH = 880, HEIGHT = 500, ROWS = 6;
    private static final Color INK = new Color(232, 229, 214);
    private static final Color GOLD = new Color(238, 204, 137);
    private static final Color MUTED = new Color(181, 179, 166);
    private final Gamepanel gp;
    private final BountyGuild guild;
    private BountyCatalog.Tier filter;
    private int selected, first;
    private boolean enter, confirming;

    BountyWindow(Gamepanel gp, BountyGuild guild) {
        this.gp = gp;
        this.guild = guild;
    }

    void reset() {
        selected = first = 0;
        confirming = false;
        filter = null;
    }

    void releaseKey(int code) { if (code == KeyEvent.VK_ENTER) enter = false; }

    private int x() { return (gp.screenWidth - WIDTH) / 2; }
    private int y() { return (gp.screenHeight - HEIGHT) / 2; }
    private Rectangle box(int x, int y, int w, int h) { return new Rectangle(x() + x, y() + y, w, h); }
    private Rectangle row(int index) { return box(22, 111 + index * 48, 318, 43); }
    private Rectangle action() { return box(704, 400, 152, 32); }
    private Rectangle second() { return box(529, 400, 165, 32); }
    private Rectangle close() { return box(745, 17, 112, 30); }
    private Rectangle prev() { return box(22, 410, 72, 28); }
    private Rectangle next() { return box(268, 410, 72, 28); }
    private Rectangle tab(int i) { return box(22 + i * 146, 68, 137, 28); }

    private List<BountyGuild.Listing> list() {
        var entries = guild.listings();
        return filter == null ? entries : entries.stream().filter(e -> e.offer().tier == filter).toList();
    }

    private BountyGuild.Listing choose(List<BountyGuild.Listing> rows) {
        if (rows.isEmpty()) return null;
        int index = Math.clamp(selected, 0, rows.size() - 1);
        return rows.get(index);
    }

    private void select(int index) {
        selected = Math.clamp(index, 0, Math.max(0, list().size() - 1));
        first = Math.clamp(first, Math.max(0, selected - ROWS + 1), selected);
        confirming = false;
    }

    private void action(BountyGuild.Listing row) {
        if (row == null) return;
        switch (guild.page()) {
            case BOARD -> guild.accept(row.offer());
            case GUILD -> guild.claim(row.entry());
            case ACTIVE, READY -> {
                if (confirming) {
                    guild.abandon(row.entry());
                    select(selected);
                } else guild.track(row.entry());
            }
            default -> { }
        }
    }

    private void abandon() {
        if (guild.page() != Page.ACTIVE && guild.page() != Page.READY) return;
        if (choose(list()) != null) confirming = !confirming;
    }

    private boolean journal() { return guild.page() != Page.BOARD && guild.page() != Page.GUILD; }
    private static final Page[] PAGES = { Page.ACTIVE, Page.READY, Page.HISTORY, Page.MAIN, Page.STARTER };
    private static final String[] TABS = { "Active", "Ready", "History", "Main Quest", "Starter Quests" };
    private static final String[] FILTERS = { "All tiers", "Novice", "Adventurer", "Veteran" };

    void key(int code) {
        switch (code) {
            case KeyEvent.VK_ESCAPE -> { if (confirming) confirming = false; else guild.close(); }
            case KeyEvent.VK_J -> guild.close();
            case KeyEvent.VK_UP -> select(selected - 1);
            case KeyEvent.VK_DOWN -> select(selected + 1);
            case KeyEvent.VK_PAGE_UP -> select(selected - ROWS);
            case KeyEvent.VK_PAGE_DOWN -> select(selected + ROWS);
            case KeyEvent.VK_BACK_SPACE -> abandon();
            case KeyEvent.VK_ENTER -> {
                if (!enter) { enter = true; action(choose(list())); }
            }
            case KeyEvent.VK_TAB -> {
                if (journal()) guild.navigate(PAGES[(List.of(PAGES).indexOf(guild.page()) + 1) % PAGES.length]);
                else if (guild.page() == Page.BOARD) {
                    int index = filter == null ? 0 : filter.ordinal() + 1;
                    filter((index + 1) % FILTERS.length);
                }
            }
        }
    }

    private void filter(int index) {
        filter = index == 0 ? null : BountyCatalog.Tier.values()[index - 1];
        selected = first = 0;
        confirming = false;
    }

    void click(int x, int y, boolean clicked) {
        if (!clicked) return;
        if (close().contains(x, y)) { guild.close(); return; }
        if (journal() || guild.page() == Page.BOARD) {
            int count = journal() ? PAGES.length : FILTERS.length;
            for (int i = 0; i < count; i++) if (tab(i).contains(x, y)) {
                if (journal()) guild.navigate(PAGES[i]); else filter(i);
                return;
            }
        }
        var rows = list();
        if (guild.page() == Page.GUILD && second().contains(x, y)) guild.guildGreeting();
        else if (action().contains(x, y)) action(choose(rows));
        else if (second().contains(x, y)) abandon();
        else if (prev().contains(x, y) && first > 0) select(first - ROWS);
        else if (next().contains(x, y) && first + ROWS < rows.size()) select(first + ROWS);
        else for (int i = 0; i < ROWS && first + i < rows.size(); i++)
            if (row(i).contains(x, y)) { select(first + i); return; }
    }

    void draw(Graphics2D original, Font font) {
        var g = (Graphics2D) original.create();
        try {
            WindowStyle.draw(g, x(), y(), WIDTH, HEIGHT);
            g.setFont(font.deriveFont(Font.BOLD, 21f));
            text(g, guild.title(), 22, 39, GOLD);
            g.setFont(font.deriveFont(13f));
            button(g, close(), "Close [Esc]", true);
            drawTabs(g);
            switch (guild.page()) {
                case MAIN -> paragraphs(g, gp.quests.objective(), 28, 133, 786);
                case STARTER -> drawStarter(g);
                default -> drawListings(g);
            }
            text(g, guild.feedback(), 22, 470, GOLD);
        } finally {
            g.dispose();
        }
    }

    private void drawTabs(Graphics2D g) {
        if (journal())
            for (int i = 0; i < PAGES.length; i++) button(g, tab(i), TABS[i], PAGES[i] == guild.page());
        else if (guild.page() == Page.BOARD) {
            for (int i = 0; i < FILTERS.length; i++)
                button(g, tab(i), FILTERS[i], filter == null ? i == 0 : i == filter.ordinal() + 1);
            text(g, "Period " + guild.period() + " · " + guild.refreshClock() + " · " + guild.activeCount(), 22, 58, MUTED);
        } else {
            text(g, guild.ranks(), 22, 62, GOLD);
            text(g, guild.counts(), 22, 84, MUTED);
        }
    }

    private void drawStarter(Graphics2D g) {
        var journal = gp.localPlayer().progression.journal;
        int y = 124;
        for (var d : progression.StarterQuests.DEFINITIONS) {
            var entry = journal.entries.get(d.id());
            text(g, d.title() + " · " + journal.state(d), 28, y, GOLD);
            text(g, d.description(), 28, y + 20, INK);
            text(g, d.coins() + " coins · " + d.xp() + " XP", 28, y + 40, MUTED);
            for (int i = 0; i < d.events().length; i++)
                text(g, d.events()[i] + "   " + (entry == null ? 0 : entry.counts[i]) + "/" + d.needed()[i],
                        28 + i * 276, y + 61, INK);
            y += 94;
        }
    }

    private void drawListings(Graphics2D g) {
        var rows = list();
        var offer = choose(rows);
        int index = Math.min(selected, rows.size() - 1);
        int start = Math.clamp(first, Math.max(0, index - ROWS + 1), Math.max(0, index));
        for (int i = 0; i < ROWS && i + start < rows.size(); i++) {
            var listed = rows.get(i + start);
            var r = row(i);
            button(g, r, "", i + start == index);
            fitText(g, listed.offer().title, r.x + 9, r.y + 17, 300, INK);
            fitText(g, BountyGuild.tierName(listed.offer().tier) + " · " + stateText(listed.state())
                    + " · " + listed.offer().issuer, r.x + 9, r.y + 34, 300, MUTED);
        }
        if (start > 0) button(g, prev(), "Prev", true);
        if (start + ROWS < rows.size()) button(g, next(), "Next", true);
        if (guild.page() == Page.GUILD) {
            text(g, "The Guild posts new requests at dawn. Return here to claim local rewards.", 22, 451, MUTED);
            button(g, second(), "About the Guild", true);
        }
        if (offer == null) {
            text(g, "No bounties in this view.", 368, 132, INK);
            if (guild.page() == Page.GUILD) {
                text(g, "Read the plaza board to take your first request.", 368, 158, MUTED);
                text(g, guild.requirement(BountyCatalog.Tier.ADVENTURER), 368, 187, INK);
                text(g, guild.requirement(BountyCatalog.Tier.VETERAN), 368, 207, INK);
            }
            return;
        }
        drawDetails(g, offer);
    }

    private void drawDetails(Graphics2D g, BountyGuild.Listing listed) {
        var o = listed.offer();
        var entry = listed.entry();
        var player = gp.localPlayer();
        text(g, o.title, 367, 132, GOLD);
        text(g, BountyGuild.tierName(o.tier) + " · " + stateText(listed.state()), 367, 154, INK);
        text(g, o.issuer + " · " + guild.settlementName(o.settlement), 367, 175, MUTED);
        int y = paragraphs(g, o.description, 367, 205, 485) + 10;
        y = paragraphs(g, guild.objective(o) + "   " + guild.progress(entry, player) + "/" + o.quantity,
                367, y, 485);
        if (!guild.directions(o).isEmpty()) y = paragraphs(g, guild.directions(o), 367, y, 485);
        text(g, "Reward · " + guild.reward(o), 367, y + 10, GOLD);
        var rewardIcon = guild.icon(BountyCatalog.item(o.rewardItem));
        if (rewardIcon != null) g.drawImage(rewardIcon.down1, x() + 367, y() + y + 17, 27, 27, null);
        if (listed.state() == State.LOCKED) text(g, guild.requirement(o.tier), 367, 374, GOLD);
        if (listed.state() == State.BLOCKED) text(g, "The recorded target is unavailable.", 367, 374, GOLD);
        switch (guild.page()) {
            case BOARD -> button(g, action(), "Accept", listed.state() == State.AVAILABLE);
            case GUILD -> button(g, action(), "Claim reward", listed.state() == State.READY_TO_TURN_IN);
            case ACTIVE, READY -> {
                button(g, action(), confirming ? "Confirm abandon" : entry.tracked ? "Untrack" : "Track", true);
                button(g, second(), confirming ? "Cancel" : "Abandon", true);
            }
            default -> { }
        }
        if (confirming) text(g, "Abandon this bounty and give up its rewards?", 367, 383, GOLD);
    }

    void drawTracker(Graphics2D original, Font font, List<BountyGuild.Entry> entries) {
        var player = gp.localPlayer();
        if (player == null || player.inWell || player.isDead || entries.isEmpty() || gp.ui.game.blocksWorld()) return;
        var g = (Graphics2D) original.create();
        try {
            g.setFont(font.deriveFont(12f));
            int x = gp.screenWidth - 304, y = 119;
            WindowStyle.draw(g, x, y, 288, 16 + entries.size() * 38);
            for (var entry : entries) {
                fitText(g, entry.offer.title, x + 12, y + 17, 266, GOLD);
                String detail = guild.state(entry, player) == State.READY_TO_TURN_IN
                        ? "Ready · " + guild.settlementName(entry.offer.settlement)
                        : guild.objective(entry.offer) + " " + guild.progress(entry, player) + "/" + entry.offer.quantity;
                fitText(g, detail, x + 12, y + 33, 266, INK);
                y += 38;
            }
        } finally { g.dispose(); }
    }

    private static String stateText(State value) { return value.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '); }

    private void button(Graphics2D g, Rectangle rectangle, String label, boolean highlighted) {
        WindowStyle.draw(g, rectangle.x, rectangle.y, rectangle.width, rectangle.height);
        g.setColor(highlighted ? GOLD : MUTED);
        if (highlighted) g.drawRoundRect(rectangle.x, rectangle.y, rectangle.width, rectangle.height, 8, 8);
        g.drawString(label, rectangle.x + (rectangle.width - g.getFontMetrics().stringWidth(label)) / 2,
                rectangle.y + rectangle.height / 2 + 5);
    }

    private void text(Graphics2D g, String value, int x, int y, Color color) {
        fitText(g, value, x() + x, y() + y, WIDTH - x - 20, color);
    }

    private static void fitText(Graphics2D g, String value, int x, int y, int width, Color color) {
        if (value == null) return;
        var metrics = g.getFontMetrics();
        if (metrics.stringWidth(value) > width) {
            int cut = value.length();
            while (cut > 0 && metrics.stringWidth(value.substring(0, cut) + "…") > width) cut--;
            value = value.substring(0, cut) + "…";
        }
        g.setColor(color);
        g.drawString(value, x, y);
    }

    private int paragraphs(Graphics2D g, String value, int x, int y, int width) {
        if (value == null || value.isBlank()) return y;
        for (String paragraph : value.split("\\R")) {
            String line = "";
            for (String word : paragraph.split("\\s+")) {
                String next = line.isEmpty() ? word : line + " " + word;
                if (!line.isEmpty() && g.getFontMetrics().stringWidth(next) > width) {
                    text(g, line, x, y, INK);
                    y += 19;
                    line = word;
                } else line = next;
            }
            text(g, line, x, y, INK);
            y += 19;
        }
        return y;
    }
}
