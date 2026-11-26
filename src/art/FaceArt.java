package art;

import java.awt.*;
import java.awt.geom.*;

/** Stable creator IDs and the vector face layer, drawn in the character rig's head coordinates. */
public record FaceArt(int eyes, int eyeColor, int mustache, int mustacheColor, int beard, int beardColor) {
    public static final String[] EYES = {"Normal","Sharp","Sleepy","Slit","Star","Heart","Glint","Spiral","Grinning"};
    public static final String[] MUSTACHES = {"None","Classic","Handlebar","Split"};
    public static final String[] BEARDS = {"None","Stubble","Short Beard","Circle Beard","Full Beard"};
    public static final FaceArt DEFAULT = new FaceArt(0,0,0,0,0,0);

    public boolean valid() {
        return eyes >= 0 && eyes < EYES.length && mustache >= 0 && mustache < MUSTACHES.length
                && beard >= 0 && beard < BEARDS.length && Hairstyles.validColor(eyeColor)
                && Hairstyles.validColor(mustacheColor) && Hairstyles.validColor(beardColor);
    }

    public void draw(Graphics2D graphics, boolean side) {
        Graphics2D g = (Graphics2D) graphics.create();
        if (side) eye(g,44.8,1);
        else { eye(g,24.8,1); eye(g,39.2,-1); }
        g.translate(side ? 45 : 32,30);
        if (side) { g.scale(.58,1); g.clip(new Rectangle2D.Double(-14,-4,20,12)); }
        if (beard != 0) drawBeard(g);
        if (mustache != 0) {
            halfMustache(g);
            g.scale(-1,1);
            halfMustache(g);
        }
        g.dispose();
    }

    private static Path2D curve(double x,double y,double... points) {
        var path = new Path2D.Double();
        path.moveTo(x,y);
        for (int i=0;i<points.length;i+=4) path.quadTo(points[i],points[i+1],points[i+2],points[i+3]);
        path.closePath();
        return path;
    }

    private static void shade(Graphics2D g,Shape shape,Color color) {
        var bounds = shape.getBounds2D();
        g.setPaint(new GradientPaint(0,(float)bounds.getMinY(),color.darker(),
                0,(float)bounds.getMaxY(),color));
        g.fill(shape);
    }

    private void eye(Graphics2D parent,double center,int sign) {
        var g = (Graphics2D)parent.create();
        g.translate(center,25.6);
        g.scale(sign,1);
        Shape iris = switch (eyes) {
            case 1 -> curve(-2.9,-3.9,-1,-3.4,2.5,-2,2.7,3.9,0,3.9,-2.8,3.9,-2.9,-3.9);
            case 2 -> curve(-2.9,-.8,0,-.6,2.9,-.8,2.5,3,0,3,-2.5,3,-2.9,-.8);
            case 8 -> curve(-3,1.4,-.2,-4.8,3,1.4,0,-.6,-3,1.4);
            default -> new Ellipse2D.Double(-2.5,-3.8,5,7.6);
        };
        shade(g,iris,Hairstyles.COLORS[eyeColor]);
        g.setColor(new Color(0xFFF0D8));
        switch (eyes) {
            case 3 -> g.fill(curve(0,-2.8,1.5,0,0,2.8,-1.5,0,0,-2.8));
            case 4 -> g.fill(curve(0,-2.5,.4,-.4,1.9,0,.4,.5,0,2.4,-.4,.5,-1.9,0,-.4,-.5,0,-2.5));
            case 5 -> g.fill(curve(0,-.7,-2.2,-3,-1.8,0,-1.6,.9,0,2,1.6,.9,1.8,0,2.2,-3,0,-.7));
            case 6 -> { g.fill(new Ellipse2D.Double(-1.7,-2.4,1.9,1.9)); g.fill(new Ellipse2D.Double(.6,-.8,1,1)); }
            case 7 -> {
                var spiral = new Path2D.Double();
                spiral.moveTo(0,0);
                for (int i=1;i<=40;i++) {
                    double a=i*.25, r=i*.049;
                    spiral.lineTo(r*Math.cos(a),1.23*r*Math.sin(a));
                }
                g.setStroke(new BasicStroke(.68f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                g.draw(spiral);
            }
        }
        g.dispose();
    }

    private void halfMustache(Graphics2D g) {
        Shape shape = switch (mustache) {
            case 1 -> curve(0,.4,-1.8,-2,-4.3,-.1,-6,1,-8,.2,-5.2,3.6,-2,2,0,1.5,0,.4);
            case 2 -> curve(0,0,-1.8,-1.8,-4,0,-8,3,-8.8,-1,-9,-2.8,-7.7,-2.7,-11,-4,-10,.4,-9,4,-4.9,2.7,-.7,2,0,0);
            default -> curve(-.5,-.6,-3.3,-.6,-7.5,1.7,-1.7,2.9,-.5,-.6);
        };
        shade(g,shape,Hairstyles.COLORS[mustacheColor]);
    }

    private void drawBeard(Graphics2D g) {
        var color=Hairstyles.COLORS[beardColor];
        if (beard==1) {
            g.setColor(color.darker());
            g.setStroke(new BasicStroke(.65f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            for(int i=-6;i<=6;i++) {
                double x=i*1.25, y=3.7-.047*x*x;
                g.draw(new Line2D.Double(x,y-1,x*1.04,y));
            }
            return;
        }
        var shape = new Area(beard==3
                ? curve(-6,0,-4,-1.6,0,-1.1,5,-1.6,6,0,7,6,0,6.6,-7,6,-6,0)
                : curve(-10,-1,-7,2,-3,2.7,0,3.7,3,2.7,7,2,10,-1,9,4,5,5.3,3,6.4,0,beard==4?8:5.8,-7,5.2,-10,-1));
        if (beard==3) shape.subtract(new Area(new Ellipse2D.Double(-4.8,-.3,9.6,3.7)));
        if (beard==4) shape.add(new Area(curve(-9,-.2,-9,-2,-10,-3,-8,1,-4,1,0,-1,4,1,8,1,10,-3,11,3,6,4,0,1,-6,4,-8,4,-9,-.2)));
        shade(g,shape,color);
    }
}
