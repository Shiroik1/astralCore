package art;

import java.awt.*;
import java.awt.geom.Path2D;

/** A one-level stair on the lower tile, with the named side facing the uphill landing. */
public enum TerrainStair {
    NORTH(0,-1), EAST(1,0), SOUTH(0,1), WEST(-1,0);

    public final int dx,dy;

    TerrainStair(int dx,int dy){this.dx=dx;this.dy=dy;}

    public void draw(Graphics2D graphics,int x,int y,int size,int lift,boolean projected){
        var g=(Graphics2D)graphics.create();
        g.translate(x,y-lift);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        double lowX=size*(1-dx)/2.0,lowY=size*(1-dy)/2.0;
        double sideX=dy*size/2.0,sideY=dx*size/2.0;
        double rise=projected?size/2.0:0;
        for(int step=0;step<6;step++){
            double a=step/6.0,b=(step+1)/6.0;
            double ax=lowX+dx*a*size,ay=lowY+dy*a*size-a*rise;
            double bx=lowX+dx*b*size,by=lowY+dy*b*size-b*rise;
            var tread=new Path2D.Double();
            tread.moveTo(ax-sideX,ay-sideY);tread.lineTo(ax+sideX,ay+sideY);
            tread.lineTo(bx+sideX,by+sideY);tread.lineTo(bx-sideX,by-sideY);tread.closePath();
            g.setColor(step%2==0?new Color(0xA69A88):new Color(0x958875));
            g.fill(tread);
            g.setColor(new Color(0x6F6558));
            g.draw(new java.awt.geom.Line2D.Double(ax-sideX,ay-sideY,ax+sideX,ay+sideY));
        }
        g.dispose();
    }
}
