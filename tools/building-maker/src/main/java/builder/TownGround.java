package builder;

import art.GroundTiles;
import art.Terrain;
import authoring.TownFiles;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Properties;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.*;

/** Cached game terrain with the same neighboring-tile transitions as the authored world. */
final class TownGround implements GroundTiles.World {
    static final int TILE=24, SIZE=TownFiles.SIZE;
    private final Properties data;
    private final GroundTiles renderer=new GroundTiles(TILE);
    private final BufferedImage buffer=new BufferedImage(TILE*SIZE,TILE*SIZE,BufferedImage.TYPE_INT_ARGB_PRE);
    final WritableImage image=new WritableImage(buffer.getWidth(),buffer.getHeight());
    private Rectangle dirty;

    TownGround(Properties data){this.data=data;}
    public Terrain terrain(int x,int y){
        return Terrain.valueOf(data.getProperty("tile."+Math.clamp(x,0,SIZE-1)+"."+Math.clamp(y,0,SIZE-1),"GRASS"));
    }
    public int level(int x,int y){return TownFiles.cliff(terrain(x,y))?1:0;}
    int elevation(int x,int y){return TownFiles.elevation(data,Math.clamp(x,0,SIZE-1),Math.clamp(y,0,SIZE-1));}
    void changed(int x,int y){
        var patch=new Rectangle(x-1,y-1,3,3);
        dirty=dirty==null?patch:dirty.union(patch);
    }
    void invalidate(){dirty=new Rectangle(0,0,SIZE,SIZE);}
    void update(){
        if(dirty==null)return;
        var r=dirty.intersection(new Rectangle(0,0,SIZE,SIZE));dirty=null;
        Graphics2D g=buffer.createGraphics();
        for(int y=r.y;y<r.y+r.height;y++)for(int x=r.x;x<r.x+r.width;x++){
            int px=x*TILE,py=y*TILE,height=elevation(x,y);
            renderer.drawCell(g,this,x,y,px,py);
            if(height>0){
                int mask=GroundTiles.mask((col,row)->elevation(col,row)>=height,x,y);
                if(mask!=GroundTiles.FULL){
                    renderer.drawCliffFace(g,new Rectangle(px,py,TILE,TILE),level(x,y));
                    renderer.drawCliffCap(g,this,x,y,mask,px,py);
                }
                g.setColor(new java.awt.Color(45,38,30,105));
                g.fillRoundRect(px+7,py+6,10,12,4,4);
                g.setColor(java.awt.Color.WHITE);
                g.drawString(Integer.toString(height),px+9,py+16);
            }
            var stair=TownFiles.stair(data,x,y);
            if(stair!=null){
                stair.draw(g,px,py,TILE,0,false);
                int highX=x+stair.dx,highY=y+stair.dy,lowX=x-stair.dx,lowY=y-stair.dy;
                boolean valid=highX>=0 && highY>=0 && highX<SIZE && highY<SIZE
                        && lowX>=0 && lowY>=0 && lowX<SIZE && lowY<SIZE
                        && elevation(highX,highY)==height+1 && elevation(lowX,lowY)==height;
                g.setColor(valid?java.awt.Color.WHITE:new java.awt.Color(0xFF9494));
                g.drawString(stair.name().substring(0,1),px+8,py+16);
            }
        }
        g.dispose();
        int x=r.x*TILE,y=r.y*TILE,w=r.width*TILE,h=r.height*TILE;
        var pixels=((java.awt.image.DataBufferInt)buffer.getRaster().getDataBuffer()).getData();
        image.getPixelWriter().setPixels(x,y,w,h,PixelFormat.getIntArgbPreInstance(),pixels,
                y*buffer.getWidth()+x,buffer.getWidth());
    }
    Image sample(Terrain tile){
        var swatch=new BufferedImage(TILE,TILE,BufferedImage.TYPE_INT_ARGB);
        var g=swatch.createGraphics();
        renderer.drawCell(g,new GroundTiles.World(){
            public Terrain terrain(int x,int y){return tile;}
            public int level(int x,int y){return TownFiles.cliff(terrain(x,y))?1:0;}
        },0,0,0,0);
        g.dispose();
        return SwingFXUtils.toFXImage(swatch,null);
    }
}
