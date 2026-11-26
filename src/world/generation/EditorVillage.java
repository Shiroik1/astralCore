package world.generation;

import art.Terrain;
import authoring.TownFiles;
import building.*;
import building.BuildingLayout.Cell;
import main.AppPaths;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static world.generation.SettlementInstance.Bounds;

/** Instantiates a saved editor canvas inside the settlement reservation. */
final class EditorVillage {
    static final int VERSION=19;
    private static Path maps(){return AppPaths.mapFile("maps").toPath();}
    static boolean selected(){return Files.isRegularFile(maps().resolve("procedural-town.properties"));}
    record Stamp(VillageLayout layout,BuildingLayout buildings){}
    static Stamp load(SettlementInstance site,VillageBlueprints catalog) throws IOException {
        var selected=TownFiles.read(maps().resolve("procedural-town.properties")).getProperty("town");
        var data=TownFiles.read(TownFiles.path(maps(),"towns",selected));
        var area=site.footprint();
        int x=area.col(),y=area.row();
        var pieces=new BuildingLayout();
        var rooms=new ArrayList<VillageLayout.Building>();
        var anchors=new ArrayList<VillageLayout.Anchor>();
        var plots=new ArrayList<VillageLayout.Plot>();
        var scenery=new ArrayList<GeneratedWorld.Placement>();
        var roads=new ArrayList<Cell>();
        var saved=new Properties();
        saved.setProperty("template",selected);
        var local=TownFiles.buildings(maps(),data);
        for(var layer:List.of(local.floors(),local.structures()))layer.forEach((c,t)->pieces.put(c.offset(x,y),t));
        int i=0;
        for(var d:local.decorations())pieces.addDecoration(new Decoration(site.id()+"_editor_"+i++,d.element(),
                d.x()+x*48,d.y()+y*48,d.flipped(),d.rotation()));
        for(String key:data.stringPropertyNames().stream().sorted().toList()){
            String[] parts=key.split("\\.");
            if(parts.length!=3)continue;
            Cell at=new Cell(x+Integer.parseInt(parts[1]),y+Integer.parseInt(parts[2]));
            String id=data.getProperty(key);
            switch(parts[0]){
                case "tile" -> {
                    Terrain tile=Terrain.valueOf(id);
                    saved.setProperty("tile."+at.col()+"."+at.row(),tile.name());
                    if(tile==Terrain.PATH || tile==Terrain.COBBLE || tile==Terrain.MOSS_PATH)roads.add(at);
                }
                case "scenery" -> scenery.add(new GeneratedWorld.Placement(TownFiles.sceneryType(id),at.col(),at.row(),TownFiles.sceneryBuilding(id)));
                case "stair","height","station","resource","meadow" -> saved.setProperty(parts[0]+"."+at.col()+"."+at.row(),id);
                case "npc" -> {
                    var profile=TownFiles.read(TownFiles.path(maps(),"characters",id));
                    profile.setProperty("profileId",id);
                    saved.setProperty("npc."+at.col()+"."+at.row(),TownFiles.encode(profile));
                }
                case "building" -> {
                    var bp=BuildingBlueprint.read(maps().resolve("blueprints/"+id+".json"));
                    for(var role:VillageLayout.Role.values())for(var preset:catalog.forRole(role)){
                        if(!preset.blueprint().id().equals(bp.id()))continue;
                        var bounds=new Bounds(at.col(),at.row(),bp.width(),bp.height());
                        var door=preset.door().offset(at.col(),at.row());
                        rooms.add(new VillageLayout.Building(role,bp.id(),bounds,door,preset.facing()));
                        var access=preset.outside().offset(at.col(),at.row());
                        if(role==VillageLayout.Role.BLACKSMITH || role==VillageLayout.Role.GENERAL_SHOP)
                            plots.add(new VillageLayout.Plot(role,bounds,access,preset.facing(),true));
                        for(var a:preset.anchors())anchors.add(new VillageLayout.Anchor(a.role(),a.cell().offset(at.col(),at.row())));
                    }
                }
            }
        }
        var meeting=new Cell(x+Integer.parseInt(data.getProperty("spawnX","25")),y+Integer.parseInt(data.getProperty("spawnY","28")));
        var plaza=new Bounds(meeting.col(),meeting.row(),1,1);
        var gate=new Cell(site.entrance().col(),site.entrance().row());
        anchors.add(new VillageLayout.Anchor("plaza_gathering",meeting));
        return new Stamp(new VillageLayout(site.id(),plaza,gate,site.entrance().facing().dx!=0,meeting,
                rooms,plots,roads,anchors,scenery,TownFiles.encode(saved)),pieces);
    }
    static void paint(GeneratedWorld world,SettlementInstance site,String encoded){
        var area=site.footprint();
        var saved=TownFiles.decode(encoded);
        var resources=new ArrayList<>(world.resources());
        for(int row=area.row();row<area.bottom();row++)for(int col=area.col();col<area.right();col++){
            var tile=Terrain.valueOf(saved.getProperty("tile."+col+"."+row,"GRASS"));
            int elevation=TownFiles.elevation(saved,col,row);
            if(elevation>0 && world.heights()!=null){
                world.heights().set(col,row,elevation);
                world.heights().reachable[col][row]=false;
            }
            if(world.heights()!=null)world.heights().setStair(col,row,TownFiles.stair(saved,col,row));
            world.ground(col,row,tile,TownFiles.cliff(tile)?1:world.tone(col,row));
            String resource=saved.getProperty("resource."+col+"."+row);
            if(resource!=null)resources.add(new GeneratedWorld.Resource(resource.equals("iron_ore")?"iron":resource,col,row));
            String meadow=saved.getProperty("meadow."+col+"."+row);
            if(meadow!=null)world.meadow(col,row,TownFiles.meadowType(meadow),3);
        }
        world.resources(resources);
    }
}
