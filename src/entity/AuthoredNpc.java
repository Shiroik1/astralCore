package entity;

import authoring.TownFiles;
import java.util.Properties;
import main.Gamepanel;

public final class AuthoredNpc extends Entity {
    public final Properties profile;
    public final TownFiles.Gender gender;
    public final authoring.CharacterService service;
    public final java.util.List<service.ServiceCatalog.Product> serviceProducts;
    public final authoring.CharacterDialogue conversation;
    private final ai.Pathfinder route;
    private int homeX,homeY,targetX,targetY;
    private long routineSlot=Long.MIN_VALUE,nextDestination;
    private int stalled;
    private building.BuildingLayout.Cell home;
    private world.generation.SettlementInstance.Bounds townBounds;

    public void placeAt(int col,int row){
        worldX=homeX=col*gp.tileSize;
        worldY=homeY=row*gp.tileSize;
        home=new building.BuildingLayout.Cell(col,row);
        if(gp.generatedWorld!=null){
            for(var village:gp.generatedWorld.settlements().all()){
                if(village.footprint().contains(col,row)){
                    townBounds=village.footprint();
                    break;
                }
            }
        }
    }
    public String conversationKey() {
        return npcId + "/" + homeX + "/" + homeY;
    }

    public String conversationStart(String previous) {
        long seed = gp.worldConfig.seed() ^ ((long) npcId.hashCode() << 32)
                ^ ((long) homeX * 0x9E3779B97F4A7C15L) ^ homeY;
        return conversation.nextStart(seed, previous);
    }

    public AuthoredNpc(Gamepanel gp,String id,Properties data){
        super(gp);
        profile=data;
        gender=TownFiles.gender(data);
        service=authoring.CharacterService.read(data);
        route=service.role()==authoring.CharacterService.Role.RESIDENT?new ai.Pathfinder(gp):null;
        var stock=new java.util.ArrayList<service.ServiceCatalog.Product>();
        for(var product:service.products()){
            try{
                var type=object.ItemType.valueOf(product.item());
                stock.add(new service.ServiceCatalog.Product(type,product.price(),product.stock(),product.restockDays()));
            }catch(IllegalArgumentException e){
                main.Log.warn("Unknown shop item "+product.item()+" for "+id);
            }
        }
        serviceProducts=java.util.List.copyOf(stock);
        conversation=authoring.CharacterDialogue.read(data);
        npcId="custom_"+id;
        name=data.getProperty("name",id);
        type=type_npc;
        int inset=gp.tileSize/4;
        solidArea.setBounds(inset,inset,gp.tileSize-2*inset,gp.tileSize-2*inset);
        solidAreaDefaultX=solidArea.x;
        solidAreaDefaultY=solidArea.y;
        direction="down";
        CharacterSprites.buildLocomotion(sprites,TownFiles.look(data));
        for(String dir:new String[]{"up","down","left","right"})sprites.put("walk_"+dir,sprites.get("run_"+dir));
        down1=sprites.get("idle_down").frames[0];
        StringBuilder greeting=new StringBuilder(data.getProperty("greeting","Hello."));
        for(int i=1;i<=3;i++)if(!data.getProperty("choice"+i,"").isBlank())
            greeting.append("\n").append(i).append(". ").append(data.getProperty("choice"+i));
        dialogueLines=java.util.List.of(greeting.toString());
    }

    @Override
    public void update(){
        boolean walking=false;
        if(route!=null && home!=null && gp.localPlayer()!=null && activeConversationCount==0
                && monster.SlimeMotion.distance(this,gp.localPlayer())<gp.tileSize*22){
            walking=walkRoutine();
        }
        moving=walking;
        animState=walking?"walk":"idle";
        updateAnimation();
    }

    private boolean walkRoutine(){
        int offset=Math.floorMod(conversationKey().hashCode(),61)-30;
        int minute=Math.floorMod((int)(gp.lighting.cycle.hour()*60)+offset,1440);
        var shift=world.ResidentProfiles.DATA.shift("villager",minute);
        boolean outside=switch(shift.activity()){
            case STROLLING, DINING, SOCIALIZING -> true;
            default -> false;
        };
        int stop=shift.activity()==world.ResidentProfiles.Activity.STROLLING?minute/60:shift.minute();
        long slot=((long)gp.lighting.cycle.day()*1440+stop)*32+shift.activity().ordinal();
        if(slot!=routineSlot || outside && stalled>150 && gp.currentTick>=nextDestination){
            routineSlot=slot;
            targetX=homeX;
            targetY=homeY;
            if(outside)chooseDestination(slot+(stalled>150?gp.currentTick:0));
            nextDestination=gp.currentTick+150;
            stalled=0;
        }
        if(worldX==targetX && worldY==targetY)return false;
        speed=1;
        route.toward(this,targetX,targetY);
        double distance=Math.hypot(stepX,stepY);
        if(distance==0){stalled++;return false;}
        int dx=(int)Math.round(stepX/distance),dy=(int)Math.round(stepY/distance);
        int x=worldX+dx,y=worldY+dy,size=gp.tileSize;
        int doorX=Math.floorDiv(x+size/2+dx*size/3,size);
        int doorY=Math.floorDiv(y+size/2+dy*size/3,size);
        gp.villageResidents.requestDoor(new building.BuildingLayout.Cell(doorX,doorY));
        var body=monster.SlimeMotion.body(this,x,y);
        if(!monster.SlimeMotion.clear(gp,body,this)
                || body.intersects(interaction.InteractionValidator.bounds(gp.localPlayer()))
                || gp.villageResidents.occupies(body) || gp.villageDefense.guardOccupies(body)
                || gp.travelers.occupies(body)){
            stalled++;
            return false;
        }
        worldX=x;worldY=y;
        stalled=0;
        return true;
    }

    private void chooseDestination(long slot){
        var random=new java.util.SplittableRandom(conversationKey().hashCode()^slot);
        int size=gp.tileSize;
        for(int attempt=0;attempt<24;attempt++){
            int col=home.col()+random.nextInt(-8,9), row=home.row()+random.nextInt(-8,9);
            if(townBounds!=null && !townBounds.contains(col,row))continue;
            if(gp.tileM.isSolid(col,row) || Math.abs(col-home.col())+Math.abs(row-home.row())<3)continue;
            var terrain=gp.tileM.terrain(col,row);
            if(attempt<16 && terrain!=art.Terrain.PATH && terrain!=art.Terrain.COBBLE
                    && terrain!=art.Terrain.MOSS_PATH)continue;
            var body=monster.SlimeMotion.body(this,col*size,row*size);
            if(!monster.SlimeMotion.clear(gp,body,this))continue;
            targetX=col*size;targetY=row*size;
            return;
        }
    }

    @Override
    protected float spriteFootFraction() {
        return CharacterSprites.FOOT_FRAC;
    }
}
