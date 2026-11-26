package authoring;

import art.*;
import java.awt.Color;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import main.MiniJson;

/** Game-independent equipment definitions and the appearance used by previews and authored NPCs. */
public final class CharacterEquipment {
    public record Entry(String id,String name,String slot,String color,String visual,String design,
                        int minLevel,int attack,int armor,int hp,int mp) {}

    private static final Map<String,Entry> CATALOG=load();

    private CharacterEquipment() {}

    public static Collection<Entry> all(){return CATALOG.values();}

    public static Entry get(String id){return CATALOG.get(id);}

    private static Map<String,Entry> load(){
        try(var in=CharacterEquipment.class.getResourceAsStream("/equipment/items.json")){
            if(in==null)throw new IOException("Missing equipment/items.json");
            var root=(Map<?,?>)MiniJson.parse(new String(in.readAllBytes(),StandardCharsets.UTF_8));
            if(!(root.get("version") instanceof Number version) || version.doubleValue()!=1)throw new IOException("Unsupported equipment catalog");
            Map<String,Entry> entries=new LinkedHashMap<>();
            for(var value:(List<?>)root.get("equipment")){
                var row=(Map<?,?>)value;
                var item=new Entry((String)row.get("id"),(String)row.get("name"),(String)row.get("slot"),
                        (String)row.get("color"),(String)row.get("visual"),(String)row.get("design"),number(row,"minLevel",1,25),
                        number(row,"attack",0,10000),number(row,"armor",0,10000),
                        number(row,"hp",0,100000),number(row,"mp",0,100000));
                if(item.name().isBlank() || !Set.of("WEAPON","SHIELD","HAIR","TORSO","PANTS","BOOTS","GLOVES","CLOAK","HEADPIECE").contains(item.slot()))
                    throw new IllegalArgumentException("Invalid equipment "+item.id());
                if(!item.color().isBlank())Color.decode(item.color());
                if(entries.putIfAbsent(item.id(),item)!=null)throw new IllegalArgumentException("Duplicate equipment "+item.id());
            }
            return Collections.unmodifiableMap(entries);
        }catch(IOException e){throw new UncheckedIOException(e);}
    }

    private static int number(Map<?,?> row,String key,int min,int max){
        Number value=(Number)row.get(key);
        int n=value.intValue();
        if(n<min || n>max || n!=value.doubleValue())throw new IllegalArgumentException("Invalid equipment "+key);
        return n;
    }

    public static void apply(CharacterArt.Look look,Properties profile){
        var base=look.outfit;
        var slots=CharacterOutfit.Slot.values();
        var colors=new Color[slots.length];
        var themes=new CharacterOutfit.Theme[slots.length];
        for(var slot:slots){
            int i=slot.ordinal();
            colors[i]=base.color(slot);
            themes[i]=base.theme(slot);
            if(slot==CharacterOutfit.Slot.HAIR)continue;
            String id=profile.getProperty("equipment."+slot.name());
            if(id==null)continue;
            if(id.isEmpty()){colors[i]=null;continue;}
            var item=equipped(slot.name(),id);
            if(!item.color().isBlank())colors[i]=Color.decode(item.color());
            String visual=item.visual();
            if(visual==null){themes[i]=CharacterOutfit.Theme.LEATHER;continue;}
            String[] design=visual.split("/",2);
            String variant=design.length==2?design[1]:"";
            switch(design[0]){
                case "theme" -> themes[i]=CharacterOutfit.Theme.valueOf(variant);
                case "ranger" -> look.rangerOutfit=RangerGear.valueOf(variant);
                case "assassin" -> look.assassinOutfit=AssassinGear.valueOf(variant);
                case "mage" -> look.mageOutfit=MageGear.valueOf(variant);
                case "priest" -> look.priestOutfit=PriestGear.valueOf(variant);
                case "berserker" -> look.berserkerOutfit=BerserkerGear.valueOf(variant);
                case "paladin" -> look.paladinOutfit=PaladinGear.valueOf(variant);
                default -> throw new IllegalArgumentException("Unknown clothing visual "+visual);
            }
        }
        var details=new CharacterOutfit.Details(themes[0],themes[1],themes[2],themes[3],themes[4],themes[5],
                base.longHair(),base.details().hairStyle());
        look.outfit=new CharacterOutfit(colors[0],colors[1],colors[2],colors[3],colors[4],colors[5],details,colors[6]);
        String weapon=profile.getProperty("equipment.WEAPON","");
        if(!weapon.isEmpty()){
            var visual=equipped("WEAPON",weapon).visual();
            if(visual!=null && visual.startsWith("bow/"))look.rangerBow=RangerGear.valueOf(visual.substring(4));
            else if(visual!=null)look.weapon=WeaponArt.Kind.valueOf(visual);
        }
        String shield=profile.getProperty("equipment.SHIELD","");
        if(!shield.isEmpty()){
            var visual=equipped("SHIELD",shield).visual();
            if(visual!=null && visual.startsWith("paladin/"))look.paladinShield=PaladinGear.valueOf(visual.substring(8));
            else look.shieldStyle="BLUE".equals(visual)?2:1;
        }
    }

    private static Entry equipped(String slot,String id){
        var item=get(id);
        if(item==null || !item.slot().equals(slot))throw new IllegalArgumentException("Invalid "+slot+" equipment "+id);
        return item;
    }
}
