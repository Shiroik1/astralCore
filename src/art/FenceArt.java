package art;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import world.WorldObjectType;

/** Connected fence rails meet at a post centered in each occupied tile. */
public final class FenceArt {
    private static final int NORTH=1,EAST=2,SOUTH=4,WEST=8;
    private record Key(WorldObjectType type,int size,int mask){}
    private static final Map<Key,ObjectArt.Sprite> CACHE=new HashMap<>();
    private static final Color WOOD=new Color(0x896953),LIGHT=new Color(0xb28d69),
            POST=new Color(0xb18c67),CAP=new Color(0xc8a27c);

    private FenceArt(){}
    public static int mask(int x,int y,BiPredicate<Integer,Integer> occupied){
        return (occupied.test(x,y-1)?NORTH:0)|(occupied.test(x+1,y)?EAST:0)
                |(occupied.test(x,y+1)?SOUTH:0)|(occupied.test(x-1,y)?WEST:0);
    }
    public static synchronized ObjectArt.Sprite sprite(WorldObjectType type,int size,int mask){
        if(mask==0)return type.sprite(size);
        return CACHE.computeIfAbsent(new Key(type,size,mask),FenceArt::draw);
    }
    /** Local collision strips relative to the object's foot. */
    public static Rectangle[] collision(int size,int mask){
        int mid=size/2, radius=Math.max(1,size/12),cy=4-(size-mid);
        int left=(mask&WEST)!=0?-mid:-radius, right=(mask&EAST)!=0?size-mid:radius;
        int top=(mask&NORTH)!=0?-mid:-radius, bottom=(mask&SOUTH)!=0?size-mid:radius;
        Rectangle across=new Rectangle(left,cy-radius,right-left,2*radius);
        if((mask&(NORTH|SOUTH))==0)return new Rectangle[]{across};
        Rectangle along=new Rectangle(-radius,cy+top,2*radius,bottom-top);
        return (mask&(WEST|EAST))==0?new Rectangle[]{along}:new Rectangle[]{across,along};
    }
    private static ObjectArt.Sprite draw(Key key){
        int size=key.size(), mask=key.mask();
        var img=new BufferedImage(size,size*2,BufferedImage.TYPE_INT_ARGB);
        var g=img.createGraphics();
        g.scale(size/48.0,size/48.0);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        boolean tall=key.type()==WorldObjectType.FENCE_TALL;
        int height=tall?29:24;
        g.setColor(new Color(62,68,51,62));g.fillOval(16,69,16,5);
        int[] rails={7,18};
        for(int h:rails){
            int y=72-h;
            if((mask&NORTH)!=0)rail(g,22,y-24,4,24);
            if((mask&WEST)!=0)rail(g,0,y-2,24,4);
            if((mask&EAST)!=0)rail(g,24,y-2,24,4);
        }
        g.setColor(POST);g.fillRoundRect(20,72-height,8,height,2,2);
        g.setColor(CAP);g.fillRoundRect(19,70-height,10,6,2,2);
        for(int h:rails)if((mask&SOUTH)!=0)rail(g,22,72-h,4,24);
        g.dispose();
        return new ObjectArt.Sprite(key.type().name(),img,size/2,2*size-4,collision(size,mask)[0],false);
    }
    private static void rail(Graphics2D g,int x,int y,int w,int h){
        g.setColor(WOOD);g.fillRect(x,y,w,h);
        g.setColor(LIGHT);g.fillRect(x,y,w>h?w:1,w>h?1:h);
    }
}
