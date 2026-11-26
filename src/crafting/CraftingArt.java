package crafting;

import art.Palette;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;

import javax.imageio.ImageIO;

/** Approved atlas icons where available; explicit simple placeholders for missing artwork. */
public final class CraftingArt {
    private static final Map<String, BufferedImage> CACHE = new HashMap<>();
    private static final Map<String, BufferedImage> INVENTORY = new HashMap<>();

    /** Prevents instantiation of this utility class. */
    private CraftingArt() {}

    /** Resolves the inventory icon result used by CraftingArt. */
    public static BufferedImage inventoryIcon(RecipeRegistry.Item item, int size) {
        return INVENTORY.computeIfAbsent(
                item.id() + ":" + size,
                key -> {
                    BufferedImage source = icon(item),
                            out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = out.createGraphics();
                    g.setRenderingHint(
                            RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    double scale =
                            Math.min(
                                    (size - 6.0) / source.getWidth(),
                                    (size - 6.0) / source.getHeight());
                    int w = Math.max(1, (int) Math.round(source.getWidth() * scale)),
                            h = Math.max(1, (int) Math.round(source.getHeight() * scale));
                    g.drawImage(source, (size - w) / 2, (size - h) / 2, w, h, null);
                    g.dispose();
                    return out;
                });
    }

    /** Resolves the icon result used by CraftingArt. */
    public static BufferedImage icon(RecipeRegistry.Item item) {
        return CACHE.computeIfAbsent(item.id(), k -> art.CraftingIcon.load(item.id(),item.place(),item.image(),item.kind(),item.equipment()));
    }
}
