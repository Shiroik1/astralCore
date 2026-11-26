package authoring;

import art.*;
import building.*;
import java.awt.Color;
import java.io.*;
import java.nio.file.*;
import java.util.Properties;

public final class TownFiles {
    public static final int SIZE=60;
    private TownFiles() {}
    public static Path path(Path maps,String folder,String id) {
        if (!id.matches("[a-z][a-z0-9_-]{0,47}")) throw new IllegalArgumentException("Use a lowercase ID starting with a letter");
        return maps.resolve(folder).resolve(id+".properties");
    }
    public static Properties read(Path path) throws IOException {
        var p=new Properties();
        try(var r=Files.newBufferedReader(path)){p.load(r);}
        return p;
    }
    public static void save(Path path,Properties p) throws IOException {
        Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(path.getParent(),"draft-", ".tmp");
        try {
            try(var w=Files.newBufferedWriter(tmp)){p.store(w,"AstralCore");}
            Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally {Files.deleteIfExists(tmp);}
    }
    // Encode a sorted sequence for the village descriptor. Names and dialogue may contain arbitrary Unicode.
    public static String encode(Properties data){
        var encoder=java.util.Base64.getUrlEncoder().withoutPadding();
        var result=new java.util.StringJoiner(".");
        for(var key:data.stringPropertyNames().stream().sorted().toList()){
            result.add(encoder.encodeToString(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            result.add(encoder.encodeToString(data.getProperty(key).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        return result.toString();
    }
    public static Properties decode(String encoded){
        var data=new Properties();
        if(encoded.isEmpty())return data;
        var fields=encoded.split("\\.",-1);
        var decoder=java.util.Base64.getUrlDecoder();
        for(int i=0;i<fields.length;i+=2)data.setProperty(
                new String(decoder.decode(fields[i]),java.nio.charset.StandardCharsets.UTF_8),
                new String(decoder.decode(fields[i+1]),java.nio.charset.StandardCharsets.UTF_8));
        return data;
    }
    public static int index(Properties p,String key){return Integer.parseInt(p.getProperty(key,"0"));}
    public enum Gender {
        MALE(0), FEMALE(37);
        public final int defaultHair;
        Gender(int defaultHair){this.defaultHair=defaultHair;}
    }

    public static Gender gender(Properties profile){
        return Gender.valueOf(profile.getProperty("gender","MALE"));
    }

    public static CharacterArt.Look look(Properties p){
        var look=new CharacterArt.Look();
        var theme=CharacterOutfit.Theme.valueOf(p.getProperty("outfit","LEATHER"));
        var base=CharacterOutfit.themed(theme,false);
        look.skin=Color.decode(p.getProperty("skin","#FBDDC6"));
        look.outfit=Hairstyles.outfit(new CharacterOutfit(null,Color.decode(p.getProperty("top","#9E8984")),
                Color.decode(p.getProperty("pants","#675F71")),base.boots(),base.gloves(),base.cloak(),base.details()),
                Integer.parseInt(p.getProperty("hair",Integer.toString(gender(p).defaultHair))),index(p,"hairColor"));
        look.face=new FaceArt(index(p,"eyes"),index(p,"eyeColor"),index(p,"mustache"),index(p,"mustacheColor"),index(p,"beard"),index(p,"beardColor"));
        CharacterEquipment.apply(look,p);
        return look;
    }
    public static String sceneryBuilding(String id){return id.startsWith("facade/")?id.substring(7):null;}
    public static world.WorldObjectType sceneryType(String id){
        String building=sceneryBuilding(id);
        return building==null ? world.WorldObjectType.valueOf(id) :
                building.equals("inn") ? world.WorldObjectType.INN : world.WorldObjectType.BUILDING;
    }
    public static int meadowType(String name){
        for(int i=0;i<GrassArt.TYPES;i++)if(name.equals(GrassArt.name(i)))return i+1;
        throw new IllegalArgumentException("Unknown meadow "+name);
    }
    public static final int MAX_ELEVATION = 3;

    public static int elevation(Properties town, int col, int row) {
        return Math.clamp(index(town, "height."+col+"."+row), 0, MAX_ELEVATION);
    }

    public static TerrainStair stair(Properties town,int col,int row) {
        String value=town.getProperty("stair."+col+"."+row);
        return value==null?null:TerrainStair.valueOf(value);
    }

    public static boolean cliff(Terrain tile){
        return tile==Terrain.TERRACE || tile==Terrain.RIM || tile.ledge() || tile==Terrain.STEPS;
    }
    public static BuildingLayout buildings(Path maps,Properties town) throws IOException {
        var layout=new BuildingLayout();
        for(String key:town.stringPropertyNames().stream().sorted().toList()){
            if(!key.startsWith("building."))continue;
            String[] at=key.split("\\.");int x=Integer.parseInt(at[1]),y=Integer.parseInt(at[2]);
            String id=town.getProperty(key);
            if(!id.matches("[a-zA-Z0-9_-]+"))throw new IOException("Invalid blueprint filename");
            var b=BuildingBlueprint.read(maps.resolve("blueprints").resolve(id+".json"));
            for(var entry:b.placedAt(x+b.anchor().col(),y+b.anchor().row()))layout.put(entry.cell(),entry.tile());
            for(var prop:b.decorationsAt(x+b.anchor().col(),y+b.anchor().row()))layout.addDecoration(prop);
        }
        for(String key:town.stringPropertyNames().stream().sorted().toList()){
            String[] at=key.split("\\.");
            if(at.length!=3)continue;
            int x=Integer.parseInt(at[1]),y=Integer.parseInt(at[2]);
            String id=town.getProperty(key);
            switch(at[0]){
                case "floor","structure" -> {
                    var cell=new BuildingLayout.Cell(x,y);
                    var tile=new BuildingLayout.Tile(id,false,false);
                    layout.put(cell,tile);
                    if(id.equals("palisade_gate"))layout.put(cell.offset(1,0),new BuildingLayout.Tile("palisade_gate_tail",false,false));
                }
                case "furniture" -> layout.addDecoration(new Decoration("town_prop_"+x+"_"+y,id,x*48+24,y*48+44,false));
            }
        }
        return layout;
    }
}
