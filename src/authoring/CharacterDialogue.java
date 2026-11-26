package authoring;

import java.util.*;

/** Reusable conversation data embedded in a character profile and its town snapshot. */
public record CharacterDialogue(String start, Map<String, Node> nodes, List<String> conversationStarts) {
    public enum Action { NONE, OFFER, TURN_IN }
    public record Choice(String text,String target) {}
    public record Node(String id,String speaker,String text,String next,List<Choice> choices,
                       Action action,String quest,String item,int amount,String reward,int rewardAmount,
                       String unavailable) {}

    public static CharacterDialogue read(Properties profile){
        String start=profile.getProperty("dialogue.start");
        if(start==null)return null;
        Map<String,Node> nodes=new LinkedHashMap<>();
        for(String id:profile.getProperty("dialogue.nodes","").split(",")){
            requireId(id,"node");
            String prefix="dialogue."+id+".";
            List<Choice> choices=new ArrayList<>();
            for(int i=1;i<=3;i++){
                String text=profile.getProperty(prefix+"choice"+i,"").strip();
                String target=profile.getProperty(prefix+"target"+i,"").strip();
                if(text.isEmpty()!=target.isEmpty())throw new IllegalArgumentException(id+" needs both choice text and destination");
                if(!text.isEmpty())choices.add(new Choice(text,target));
            }
            var node=new Node(id,profile.getProperty(prefix+"speaker","").strip(),profile.getProperty(prefix+"text",""),
                    profile.getProperty(prefix+"next","").strip(),List.copyOf(choices),
                    Action.valueOf(profile.getProperty(prefix+"action","NONE")),
                    profile.getProperty(prefix+"quest","").strip(),profile.getProperty(prefix+"item","").strip(),
                    quantity(profile,prefix+"amount"),profile.getProperty(prefix+"reward","").strip(),
                    quantity(profile,prefix+"rewardAmount"),profile.getProperty(prefix+"unavailable","").strip());
            if(nodes.putIfAbsent(id,node)!=null)throw new IllegalArgumentException("Duplicate dialogue node "+id);
        }
        if(!nodes.containsKey(start))throw new IllegalArgumentException("Choose an existing start node");
        for(var n:nodes.values()){
            if(n.text().isBlank())throw new IllegalArgumentException("Enter dialogue text for "+n.id());
            if(!n.next().isEmpty() && !n.choices().isEmpty())throw new IllegalArgumentException(n.id()+" has both choices and a continue destination");
            target(nodes,n.next());
            for(var choice:n.choices())target(nodes,choice.target());
            if(n.action()!=Action.NONE)requireId(n.quest(),"quest");
            if(n.action()==Action.TURN_IN){
                itemId(n.item());
                if(!n.reward().isEmpty())itemId(n.reward());
                if(n.unavailable().isEmpty())throw new IllegalArgumentException(n.id()+" needs a destination for unavailable turn-ins");
                target(nodes,n.unavailable());
            }
        }
        var starts = new LinkedHashSet<String>();
        starts.add(start);
        for (String opening : additionalStarts(profile)) {
            if (!nodes.containsKey(opening))
                throw new IllegalArgumentException("Unknown conversation start " + opening);
            starts.add(opening);
        }
        return new CharacterDialogue(start, Collections.unmodifiableMap(nodes), List.copyOf(starts));
    }

    public static List<String> additionalStarts(Properties profile) {
        return Arrays.stream(profile.getProperty("dialogue.conversationStarts", profile.getProperty("dialogue.dailyStarts", "")).split(","))
                .map(String::strip).filter(id -> !id.isEmpty()).distinct().toList();
    }

    /** Walk the same shuffled order on each visit, including after a save reload. */
    public String nextStart(long seed, String previous) {
        if (conversationStarts.size() == 1) return start;
        var order = new ArrayList<>(conversationStarts);
        Collections.shuffle(order, new Random(seed));
        return order.get((order.indexOf(previous) + 1) % order.size());
    }

    private static void target(Map<String,Node> nodes,String target){
        if(!target.isEmpty() && !nodes.containsKey(target))throw new IllegalArgumentException("Unknown dialogue destination "+target);
    }

    public static void requireId(String id,String label){
        if(!id.matches("[a-z][a-z0-9_-]{0,47}"))throw new IllegalArgumentException("Use a lowercase "+label+" ID starting with a letter");
    }

    private static void itemId(String id){
        if(!id.matches("[A-Z][A-Z0-9_]{0,63}"))throw new IllegalArgumentException("Use a game item ID such as IRON_ORE");
    }

    private static int quantity(Properties p,String key){
        int n=Integer.parseInt(p.getProperty(key,"1").strip());
        if(n<1 || n>1000)throw new IllegalArgumentException("Item quantities must be from 1 to 1000");
        return n;
    }
}
