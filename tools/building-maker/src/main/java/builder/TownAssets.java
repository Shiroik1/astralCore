package builder;

import art.*;
import building.*;
import world.WorldObjectType;
import authoring.TownFiles;
import java.awt.image.BufferedImage;
import java.util.*;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.Image;

/** Palette entries retain their runtime catalog ID and placement layer. */
final class TownAssets {
    record Entry(String layer,String id) {}
    record Stamp(Image image,int x,int y) {}
    final Map<String,Entry> brushes=new LinkedHashMap<>();
    private final Map<Entry,Stamp> cache=new HashMap<>();
    private final BuildTextures textures=new BuildTextures(48);

    private final Map<String,Map<?,?>> crafting=new HashMap<>();
    TownAssets(){
        try(var in=TownAssets.class.getResourceAsStream("/crafting/recipes.json")){
            var catalog=(Map<?,?>)main.MiniJson.parse(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            for(var value:(List<?>)catalog.get("items")){
                var item=(Map<?,?>)value;
                String id=(String)item.get("id");
                if(Set.of("workbench","campfire","forge","chest").contains(item.get("place")))
                    add("Station","station",id,(String)item.get("name"));
                else if(Set.of("iron_ore","stone","twig").contains(id))
                    add("Resource","resource",id,(String)item.get("name"));
                else continue;
                crafting.put(id,item);
            }
        }catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
        for(var type:WorldObjectType.values()){
            if(type==WorldObjectType.INN || type==WorldObjectType.BUILDING)continue;
            String label=type.name().toLowerCase(Locale.ROOT).replace('_',' ');
            if(type.swaysInWind())label+=" tree";
            if(type.name().startsWith("LANTERN"))label+=" lamp";
            add("Scenery","scenery",type.name(),label);
        }
        for(var id:BuildingCatalog.ids())add("Facade","scenery","facade/"+id,id);
        for(var e:BuildElements.all())if(!e.id().equals("palisade_gate_tail"))
            add("Construction",e.shape().ground()?"floor":"structure",e.id(),e.name());
        for(var p:PropCatalog.all())add("Furniture","furniture",p.id(),p.name());
        for(int i=0;i<GrassArt.TYPES;i++)if(GrassArt.name(i)!=null)
            add("Meadow","meadow",GrassArt.name(i),GrassArt.name(i).replace('_',' '));
    }
    private void add(String group,String layer,String id,String name){
        brushes.put(group+": "+name,new Entry(layer,id));
    }
    Stamp stamp(Entry entry){return cache.computeIfAbsent(entry,this::load);}
    private record Connected(Entry entry,int mask){}
    private final Map<Connected,Stamp> connected=new HashMap<>();
    Stamp mapStamp(Entry entry,Properties data,int x,int y){
        if(entry.layer().equals("scenery") && TownFiles.sceneryType(entry.id()).isFence()){
            int mask=FenceArt.mask(x,y,(col,row)->{
                String neighbor=data.getProperty("scenery."+col+"."+row);
                return neighbor!=null && TownFiles.sceneryType(neighbor).isFence();
            });
            if(mask==0)return stamp(entry);
            return connected.computeIfAbsent(new Connected(entry,mask),key->{
                var sprite=FenceArt.sprite(TownFiles.sceneryType(entry.id()),48,key.mask());
                return new Stamp(SwingFXUtils.toFXImage(sprite.image,null),24-sprite.footX,44-sprite.footY);
            });
        }
        boolean floor=entry.layer().equals("floor");
        if(!floor && !entry.layer().equals("structure"))return stamp(entry);
        int mask=0;
        var shape=BuildElements.get(entry.id()).shape();
        for(int i=0;i<4;i++){
            int nx=x+BuildingLayout.DC[i],ny=y+BuildingLayout.DR[i];
            String next=data.getProperty(entry.layer()+"."+nx+"."+ny);
            if(!floor && next==null && "palisade_gate".equals(data.getProperty("structure."+(nx-1)+"."+ny)))next="palisade_gate_tail";
            if(next==null)continue;
            if(floor ? shape!=BuildElements.Shape.STAIRS || next.equals(entry.id())
                    : PalisadeArt.accepts(next)==PalisadeArt.accepts(entry.id()))mask|=1<<i;
        }
        if(mask==0)return stamp(entry);
        return connected.computeIfAbsent(new Connected(entry,mask),key->{
            var img=textures.get(key.entry().id(),key.mask(),false,false);
            return new Stamp(SwingFXUtils.toFXImage(img,null),0,48-img.getHeight());
        });
    }
    private Stamp load(Entry e){
        BufferedImage image;
        int x=0,y=0;
        switch(e.layer()){
            case "scenery" -> {
                String building=TownFiles.sceneryBuilding(e.id());
                var s=building==null ? TownFiles.sceneryType(e.id()).sprite(48) : BuildingCatalog.get(building,Map.of(),48).sprite();
                image=s.image;x=24-s.footX;y=44-s.footY;
            }
            case "furniture" -> {
                var s=textures.prop(e.id(),false);
                image=s.image();x=24-s.anchorX();y=44-s.anchorY();
            }
            case "station","resource" -> {
                var item=crafting.get(e.id());
                String place=(String)item.get("place");
                var source=CraftingIcon.load(e.id(),place,(String)item.get("image"),(String)item.get("kind"),false);
                int w=switch(place){case "workbench"->81;case "forge"->72;case ""->32;default->48;};
                image=new BufferedImage(w,w*source.getHeight()/source.getWidth(),BufferedImage.TYPE_INT_ARGB);
                var g=image.createGraphics();g.drawImage(source,0,0,w,image.getHeight(),null);g.dispose();
                x=24-w/2;y=44-image.getHeight();
            }
            case "meadow" -> {
                int i=TownFiles.meadowType(e.id())-1;
                try(var in=GrassArt.class.getResourceAsStream("/scenery/meadow/"+e.id()+".png")){
                    var sheet=javax.imageio.ImageIO.read(in);
                    image=sheet.getSubimage(GrassArt.BEND_FRAMES/2*GrassArt.width(i),0,GrassArt.width(i),GrassArt.height(i));
                    x=24-image.getWidth()/2;y=44-GrassArt.rootY(i);
                }catch(java.io.IOException ex){throw new java.io.UncheckedIOException(ex);}
            }
            default -> {image=textures.get(e.id(),0,false,false);y=48-image.getHeight();}
        }
        return new Stamp(SwingFXUtils.toFXImage(image,null),x,y);
    }
}
