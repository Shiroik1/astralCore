package art;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;

public final class CraftingIcon {
    private CraftingIcon() {}
    public static BufferedImage load(String id,String place,String path,String kind,boolean equipment) {
        if (art.PalisadeArt.accepts(place))
            return art.PalisadeArt.frame(place, 10, false, false, 48);
        if (!path.isEmpty())
            try (InputStream in = CraftingIcon.class.getResourceAsStream(path)) {
                if (in == null) throw new IOException("Missing declared image " + path);
                BufferedImage source = ImageIO.read(in);
                if (source == null) throw new IOException("Invalid image");
                // Building material icons use the isolated first atlas cell.
                if (place.equals("floor")
                        || place.equals("wall")
                        || place.equals("door"))
                    source = source.getSubimage(0, 0, 96, source.getHeight());
                return source;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        BufferedImage out = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(
                id.contains("iron")
                        ? Palette.IRON
                        : id.equals("fiber")
                                ? Palette.FOLIAGE
                                : id.equals("charcoal")
                                        ? new Color(0x554B50)
                                        : Palette.WOOD);
        if (id.equals("rope")) {
            g.setColor(new Color(0xCEAD85));
            g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i < 3; i++) g.drawOval(14 + i * 3, 10 + i * 5, 29 - i * 6, 38 - i * 8);
            g.drawLine(28, 43, 45, 53);
        } else if (id.endsWith("fish") || kind.equals("food")) {
            g.setColor(
                    id.equals("raw_fish") || id.equals("river_fish")
                            ? Palette.WATER
                            : Palette.ROOF_CORAL);
            g.fillOval(12, 20, 33, 20);
            g.fillPolygon(new int[] {12, 3, 3}, new int[] {30, 20, 40}, 3);
            g.setColor(Palette.IRON);
            g.fillOval(35, 25, 4, 4);
            if (id.equals("herbal_drink")) {
                g.setColor(Palette.WOOD_LIGHT);
                g.fillRoundRect(15, 13, 30, 38, 6, 6);
                g.setColor(Palette.FOLIAGE);
                g.fillOval(20, 20, 20, 7);
            }
        } else if (id.equals("fishing_rod")) {
            g.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(12, 53, 43, 9);
            g.setColor(Palette.PLASTER);
            g.setStroke(new BasicStroke(2));
            g.drawLine(43, 9, 49, 46);
            g.drawArc(43, 42, 6, 8, 180, 190);
        } else if (id.equals("twig") || id.equals("wooden_arrow")) {
            g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(15, 50, 47, 12);
            g.drawLine(30, 32, 18, 19);
        } else if (id.equals("fiber")) {
            for (int i = 0; i < 4; i++) g.fillRoundRect(18 + i * 6, 10 + i * 2, 5, 43, 5, 5);
        } else if (equipment) {
            g.setStroke(new BasicStroke(7, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(24, 53, 37, 12);
            if (kind.equals("axe")) g.fillRoundRect(14, 12, 37, 12, 5, 5);
            else g.fillPolygon(new int[] {29, 37, 44, 34}, new int[] {39, 5, 15, 41}, 4);
        } else if (place.equals("campfire")) {
            g.setColor(Palette.MORTAR);
            g.fillOval(7, 39, 50, 18);
            g.setColor(Palette.GOLD);
            g.fillPolygon(new int[] {20, 32, 43}, new int[] {46, 9, 46}, 3);
            g.setColor(Palette.GLOW);
            g.fillOval(27, 29, 12, 19);
        } else if (place.equals("chest")) {
            g.fillRoundRect(7, 18, 50, 36, 8, 8);
            g.setColor(Palette.WOOD_LIGHT);
            g.fillRect(8, 30, 48, 5);
            g.setColor(Palette.GOLD);
            g.fillRect(28, 30, 8, 12);
        } else
            g.fillPolygon(
                    new int[] {13, 29, 49, 54, 39, 12}, new int[] {26, 12, 19, 40, 53, 44}, 6);
        g.dispose();
        return out;
    }
}
