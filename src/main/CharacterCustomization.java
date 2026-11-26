package main;

import art.*;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.util.LinkedHashMap;
import java.util.Map;

/** Mouse-first appearance step; all hairstyles are usable with every appearance. */
public final class CharacterCustomization {
    private final Gamepanel g;
    public int style, color = 1;
    private static final String[] TABS = {"Hair 01–20", "Hair 21–40", "Eyes", "Mustache", "Beard"};
    private int eyes, eyeColor, mustache, mustacheColor, beard, beardColor;
    private int page, view;

    public FaceArt face() { return new FaceArt(eyes,eyeColor,mustache,mustacheColor,beard,beardColor); }

    private int count() {
        return switch (page) {
            case 2 -> FaceArt.EYES.length;
            case 3 -> FaceArt.MUSTACHES.length;
            case 4 -> FaceArt.BEARDS.length;
            default -> 20;
        };
    }

    private int selectedStyle() {
        return switch(page) { case 2 -> eyes; case 3 -> mustache; case 4 -> beard; default -> style; };
    }

    private void select(int id) {
        switch(page) { case 2 -> eyes=id; case 3 -> mustache=id; case 4 -> beard=id; default -> style=id; }
    }

    private String label(int id) {
        return switch(page) {
            case 2 -> FaceArt.EYES[id];
            case 3 -> FaceArt.MUSTACHES[id];
            case 4 -> FaceArt.BEARDS[id];
            default -> Hairstyles.NAMES[id];
        };
    }

    private int tint() {
        return switch(page) { case 2 -> eyeColor; case 3 -> mustacheColor; case 4 -> beardColor; default -> color; };
    }

    private void tint(int id) {
        switch(page) { case 2 -> eyeColor=id; case 3 -> mustacheColor=id; case 4 -> beardColor=id; default -> color=id; }
    }

    private boolean initialized;
    private final Map<String, BufferedImage> images =
            new LinkedHashMap<>(64, .75f, true) {
                /** Removes the eldest entry for . */
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
                    return size() > 256;
                }
            };

    /**
     * Creates a CharacterCustomization instance and initializes the state required by its
     * collaborators.
     */
    public CharacterCustomization(Gamepanel g) {
        this.g = g;
    }

    /** Restores this component to its initial runtime state. */
    public void reset() {
        initialized = false;
        view = 0;
        images.clear();
    }

    /** Performs the open operation for CharacterCustomization. */
    public void open() {
        if (!initialized) {
            style = g.keyH.selectedGenderIndex == 1 ? 20 : 0;
            color = 5;
            eyes = mustache = beard = eyeColor = 0;
            mustacheColor = beardColor = color;
            initialized = true;
        }
        page = style / 20;
        g.keyH.characterCreationStep = 2;
        g.keyH.enteringCharacterName = false;
    }

    /** Resolves the tile result used by CharacterCustomization. */
    public Rectangle tile(int i) {
        return new Rectangle(380 + (i % 5) * 166, 132 + (i / 5) * 108, 154, 100);
    }

    /** Resolves the swatch result used by CharacterCustomization. */
    public Rectangle swatch(int i) {
        return new Rectangle(380 + i * 40, 590, 32, 32);
    }

    /** Resolves the tab result used by CharacterCustomization. */
    public Rectangle tab(int i) {
        return new Rectangle(380 + i * 166, 83, 154, 36);
    }

    /** Resolves the rotate result used by CharacterCustomization. */
    public Rectangle rotate(int i) {
        return new Rectangle(39 + i * 105, 455, 96, 34);
    }

    /** Resolves the create result used by CharacterCustomization. */
    public Rectangle create() {
        return new Rectangle(g.screenWidth - 260, 650, 220, 44);
    }

    /** Resolves the back result used by CharacterCustomization. */
    public Rectangle back() {
        return new Rectangle(36, 650, 160, 44);
    }

    /** Performs the back to name operation for CharacterCustomization. */
    private void backToName() {
        g.keyH.characterCreationStep = 0;
        g.keyH.enteringCharacterName = true;
    }

    /** Resolves the gender result used by CharacterCustomization. */
    private Rectangle gender(int i) {
        return new Rectangle(40 + i * 150, 606, 140, 30);
    }

    /** Advances this component for one simulation tick. */
    public void update(int x, int y, boolean clicked) {
        if (!clicked) return;
        for (int i = 0; i < 2; i++)
            if (gender(i).contains(x, y)) {
                g.keyH.selectedGenderIndex = i;
                return;
            }
        for (int i = 0; i < TABS.length; i++)
            if (tab(i).contains(x, y)) {
                page = i;
                return;
            }
        for (int i = 0; i < count(); i++)
            if (tile(i).contains(x, y)) {
                select(page < 2 ? page * 20 + i : i);
                return;
            }
        for (int i = 0; i < Hairstyles.COLORS.length; i++)
            if (swatch(i).contains(x, y)) {
                tint(i);
                return;
            }
        for (int i = 0; i < 3; i++)
            if (rotate(i).contains(x, y)) {
                view = i;
                return;
            }
        if (back().contains(x, y)) {
            backToName();
            return;
        }
        if (create().contains(x, y))
            g.ui.confirmCharacterCreation(g.keyH.selectedClassIndex, g.keyH.selectedGenderIndex);
    }

    /** Performs the key operation for CharacterCustomization. */
    public void key(int key) {
        int step = switch(key) {
            case KeyEvent.VK_A, KeyEvent.VK_LEFT -> -1;
            case KeyEvent.VK_D, KeyEvent.VK_RIGHT -> 1;
            default -> 0;
        };
        if (step != 0) {
            select(Math.floorMod(selectedStyle()+step, page < 2 ? Hairstyles.COUNT : count()));
            if (page < 2) page = style / 20;
        }
        if (key == KeyEvent.VK_W || key == KeyEvent.VK_UP) tint(Math.floorMod(tint()-1, Hairstyles.COLORS.length));
        if (key == KeyEvent.VK_S || key == KeyEvent.VK_DOWN) tint((tint()+1)%Hairstyles.COLORS.length);
        if (key == KeyEvent.VK_Q) view = Math.floorMod(view - 1, 3);
        if (key == KeyEvent.VK_E) view = (view + 1) % 3;
        if (key == KeyEvent.VK_TAB) page = (page + 1) % TABS.length;
        if (key == KeyEvent.VK_ESCAPE) backToName();
        if (key == KeyEvent.VK_ENTER)
            g.ui.confirmCharacterCreation(g.keyH.selectedClassIndex, g.keyH.selectedGenderIndex);
    }

    /** Resolves the portrait result used by CharacterCustomization. */
    private BufferedImage portrait(int id, int direction, int size, boolean thumbnail) {
        int hair = thumbnail && page < 2 ? id : style;
        var preview = new FaceArt(thumbnail && page==2 ? id : eyes, eyeColor,
                thumbnail && page==3 ? id : mustache, mustacheColor,
                thumbnail && page==4 ? id : beard, beardColor);
        String key = preview + "/" + hair + "/" + page + "/" + id
                        + "/"
                        + color
                        + "/"
                        + direction
                        + "/"
                        + size
                        + "/"
                        + thumbnail
                        + "/"
                        + g.keyH.selectedClassIndex
                        + "/"
                        + g.keyH.selectedGenderIndex;
        return images.computeIfAbsent(
                key,
                k -> {
                    CharacterArt.Look look = new CharacterArt.Look();
                    look.shadow = false;
                    // Preview the actual zero-stat starting wardrobe, with permanent hair.
                    CharacterOutfit outfit =
                            new CharacterOutfit(
                                    null,
                                    g.keyH.selectedGenderIndex == 1
                                            ? object.EquipmentDatabase.color(
                                                    object.ItemType.WHITE_TOP, art.Palette.PLASTER)
                                            : null,
                                    object.EquipmentDatabase.color(
                                            object.ItemType.BROWN_LONGYI, art.Palette.TIMBER),
                                    null,
                                    null,
                                    null,
                                    new CharacterOutfit.Details(
                                            CharacterOutfit.Theme.LEATHER,
                                            CharacterOutfit.Theme.LEATHER,
                                            CharacterOutfit.Theme.LONGYI,
                                            CharacterOutfit.Theme.LEATHER,
                                            CharacterOutfit.Theme.LEATHER,
                                            CharacterOutfit.Theme.LEATHER,
                                            false),
                                    null);
                    look.face = preview;
                    look.outfit = Hairstyles.outfit(outfit, hair, color);
                    if (thumbnail) return HairArt.thumbnail(look, 132);
                    look.weapon = WeaponArt.Kind.NONE;
                    return CharacterArt.render(
                            direction == 0
                                    ? CharacterArt.Dir.DOWN
                                    : direction == 1 ? CharacterArt.Dir.RIGHT : CharacterArt.Dir.UP,
                            new CharacterArt.Pose(),
                            look,
                            size);
                });
    }

    /** Performs the button operation for CharacterCustomization. */
    private void button(Graphics2D d, Font font, Rectangle r, String label, boolean selected) {
        WindowStyle.draw(d, r.x, r.y, r.width, r.height);
        d.setColor(selected ? new Color(0xD9B77D) : Color.WHITE);
        if (selected) d.drawRoundRect(r.x + 3, r.y + 3, r.width - 6, r.height - 6, 8, 8);
        d.setFont(font.deriveFont(13f));
        d.drawString(label, r.x + (r.width - d.getFontMetrics().stringWidth(label)) / 2, r.y + 23);
    }

    /** Renders this component into the supplied Java2D graphics context. */
    public void draw(Graphics2D d, Font font) {
        d.setColor(new Color(0x151A24));
        d.fillRect(0, 0, g.screenWidth, g.screenHeight);
        d.setFont(font.deriveFont(Font.BOLD, 27));
        d.setColor(Color.WHITE);
        d.drawString("Customize " + g.ui.pendingCharacterName, 36, 43);
        d.setFont(font.deriveFont(12f));
        d.setColor(new Color(0xB4BDCA));
        d.drawString(
                "Choose a feature and a color. Rotate the preview to see it in profile.",
                36,
                69);
        WindowStyle.draw(d, 28, 99, 326, 525);
        d.setColor(new Color(0xE4DECF));
        d.fillRoundRect(47, 133, 288, 300, 16, 16);
        d.drawImage(portrait(style, view, 280, false), 51, 140, null);
        String[] views = {"Front", "Side", "Back"};
        for (int i = 0; i < 3; i++) button(d, font, rotate(i), views[i], view == i);
        d.setColor(Color.WHITE);
        d.setFont(font.deriveFont(Font.BOLD, 16));
        d.drawString(label(selectedStyle()), 46, 523);
        d.setFont(font.deriveFont(13f));
        d.setColor(Hairstyles.COLORS[tint()]);
        d.fillOval(47, 542, 15, 15);
        d.setColor(Color.WHITE);
        d.drawString(Hairstyles.COLOR_NAMES[tint()], 71, 555);
        for (int i = 0; i < TABS.length; i++) button(d,font,tab(i),TABS[i],page==i);
        for (int i = 0; i < count(); i++) {
            int id = page < 2 ? page * 20 + i : i;
            Rectangle r = tile(i);
            d.setColor(id == selectedStyle() ? new Color(0xCFC4B0) : new Color(0xE7E0D3));
            d.fillRoundRect(r.x, r.y, r.width, r.height, 9, 9);
            if (id == selectedStyle()) {
                d.setColor(new Color(0xD9B77D));
                d.setStroke(new BasicStroke(2));
                d.drawRoundRect(r.x - 2, r.y - 2, r.width + 4, r.height + 4, 9, 9);
            }
            d.drawImage(portrait(id, 0, 105, true), r.x + 11, r.y - 9, null);
            d.setFont(font.deriveFont(10f));
            d.setColor(new Color(0x51474B));
            String label = label(id);
            d.drawString(
                    label, r.x + (r.width - d.getFontMetrics().stringWidth(label)) / 2, r.y + 91);
        }
        d.setFont(font.deriveFont(12f));
        d.setColor(Color.WHITE);
        d.drawString((page < 2 ? "Hair" : TABS[page]) + " color", 380, 579);
        for (int i = 0; i < Hairstyles.COLORS.length; i++) {
            Rectangle r = swatch(i);
            d.setColor(Hairstyles.COLORS[i]);
            d.fillRoundRect(r.x, r.y, r.width, r.height, 7, 7);
            if (i == tint()) {
                d.setColor(Color.WHITE);
                d.setStroke(new BasicStroke(2));
                d.drawRoundRect(r.x - 3, r.y - 3, r.width + 6, r.height + 6, 9, 9);
            }
        }
        for (int i = 0; i < 2; i++)
            button(d, font, gender(i), i == 0 ? "Male" : "Female", g.keyH.selectedGenderIndex == i);
        button(d, font, back(), "Back to name", false);
        button(d, font, create(), "Create character", false);
        d.setFont(font.deriveFont(10f));
        d.setColor(new Color(0xB4BDCA));
        d.drawString("Tab: category   A/D: style   W/S: color   Q/E: rotate   Enter: create", 230, 677);
    }
}
