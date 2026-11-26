package authoring;

import java.util.*;

/** Service settings stored with an authored character, independent of a particular town. */
public record CharacterService(Role role, List<String> rumors, boolean customStock,
                               List<Product> products, boolean buys, int restPrice,
                               boolean upgrades, boolean recipes, boolean commissions) {
    public enum Role {
        RESIDENT("Resident",""), INNKEEPER("Innkeeper","innkeeper"),
        STORE_OWNER("Store owner","shopkeeper"), BLACKSMITH("Blacksmith","blacksmith");

        public final String label, catalogKey;
        Role(String label,String catalogKey){
            this.label=label;
            this.catalogKey=catalogKey;
        }
        @Override public String toString(){return label;}
    }

    public record Product(String item,int price,int stock,int restockDays) {}

    public static CharacterService read(Properties profile){
        var role=Role.valueOf(profile.getProperty("service.role","RESIDENT"));
        boolean customStock=enabled(profile,"customStock",false);
        List<Product> products=new ArrayList<>();
        if(role!=Role.RESIDENT && customStock){
            Set<String> seen=new HashSet<>();
            for(String raw:profile.getProperty("service.stock","").lines().toList()){
                if(raw.isBlank())continue;
                String[] fields=raw.strip().split("\\s+");
                if(fields.length!=4 || !fields[0].matches("[A-Z][A-Z0-9_]*"))
                    throw new IllegalArgumentException("Stock rows need ITEM_ID PRICE STOCK RESTOCK_DAYS");
                if(!seen.add(fields[0]))throw new IllegalArgumentException("Duplicate stock item "+fields[0]);
                products.add(new Product(fields[0],integer(fields[1],1,1000000,"Price"),
                        integer(fields[2],0,999,"Stock"),integer(fields[3],0,365,"Restock days")));
            }
        }
        return new CharacterService(role,profile.getProperty("service.rumors","").lines()
                .map(String::strip).filter(line->!line.isEmpty()).toList(),customStock,List.copyOf(products),
                enabled(profile,"buys",true),role==Role.INNKEEPER
                ? integer(profile.getProperty("service.restPrice","15"),1,1000000,"Rest price"):15,
                enabled(profile,"upgrades",true),enabled(profile,"recipes",true),enabled(profile,"commissions",true));
    }

    private static boolean enabled(Properties data,String key,boolean fallback){
        return Boolean.parseBoolean(data.getProperty("service."+key,Boolean.toString(fallback)));
    }

    private static int integer(String value,int min,int max,String label){
        try{
            int number=Integer.parseInt(value.strip());
            if(number>=min && number<=max)return number;
        }catch(NumberFormatException ignored){}
        throw new IllegalArgumentException(label+" must be from "+min+" to "+max);
    }
}
