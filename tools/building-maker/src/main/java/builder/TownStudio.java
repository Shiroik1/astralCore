package builder;

import art.*;
import authoring.TownFiles;
import building.BuildingBlueprint;
import java.nio.file.*;
import java.util.*;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.scene.input.*;
import javafx.scene.shape.Rectangle;
import java.awt.Point;

final class TownStudio {
    private final Path maps;
    private final Properties data=new Properties();
    private final Stage window=new Stage();
    private final TextField id=new TextField();
    private final Label status=new Label();
    private final Map<String,BuildingBlueprint> blueprints=new TreeMap<>();
    private final Map<String,javafx.scene.image.Image> stamps=new HashMap<>();
    private final BuildTextures textures=new BuildTextures(24);
    private final Canvas map=new Canvas(720,720);
    private final ComboBox<String> brush=new ComboBox<>();

    TownStudio(Path project){maps=project.resolve("maps");}

    private interface Action {void run() throws Exception;}
    private Button button(String title,Action action){
        var b=new Button(title);
        b.setOnAction(e->{try{action.run();}catch(Exception ex){status.setText(ex.getMessage());}});
        return b;
    }
    private void show(String title,Pane root){
        window.setTitle(title);
        window.setScene(new Scene(root));
        window.show();
    }
    private HBox files(String folder, Runnable sync,Runnable refresh) {
        var existing=new ComboBox<String>();
        existing.setPromptText("Saved designs");
        try{existing.getItems().setAll(ids(folder,".properties"));}catch(Exception ex){status.setText(ex.getMessage());}
        existing.setOnAction(e->{if(existing.getValue()!=null)id.setText(existing.getValue());});
        return new HBox(6,new Label("ID"),id,existing,button("Open",()->{
            var p=TownFiles.read(TownFiles.path(maps,folder,id.getText()));
            data.clear();data.putAll(p);refresh.run();status.setText("Opened "+id.getText());
        }),button("Save",()->{
            sync.run();TownFiles.save(TownFiles.path(maps,folder,id.getText()),data);
            existing.getItems().setAll(ids(folder,".properties"));status.setText("Saved "+id.getText());
        }));
    }
    private List<String> ids(String dir,String suffix)throws Exception{
        Path path=maps.resolve(dir);
        if(!Files.exists(path))return List.of();
        try(var stream=Files.list(path)){
            return stream.map(p->p.getFileName().toString()).filter(n->n.endsWith(suffix))
                    .map(n->n.substring(0,n.length()-suffix.length())).sorted().toList();
        }
    }

    private static final String[] TILES=Arrays.stream(Terrain.values()).filter(tile->!TownFiles.cliff(tile)).map(Enum::name).toArray(String[]::new);
    private TownAssets assets;
    private enum Tool { Brush, Rectangle, Fill, Eraser }
    private final ComboBox<Tool> tool=new ComboBox<>();
    private final CheckBox grid=new CheckBox("Grid");
    private final Rectangle cursor=new Rectangle();
    private final Deque<Properties> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private Properties before;
    private Point start,last;
    private boolean erase;
    private int cellSize=24;
    private TownGround ground;
    private final Label coords=new Label(),generation=new Label();
    private static final String ELEVATION = "Elevation ";
    private static final String STAIRS = "Stairs ";
    private boolean stairBrush(){return brush.getValue().startsWith(STAIRS);}
    private boolean elevationBrush(){return brush.getValue().startsWith(ELEVATION);}
    private int selectedElevation(){return Integer.parseInt(brush.getValue().substring(ELEVATION.length()));}
    private boolean terrainBrush(){return stairBrush() || elevationBrush() || Arrays.asList(TILES).contains(brush.getValue());}

    void level(){
        assets=new TownAssets();
        ground=new TownGround(data);
        ground.invalidate();
        id.setText("my_town");
        brush.getItems().addAll("Player spawn","Erase placement");
        try{
            for(var key:ids("blueprints",".json")){
                if(key.equals("settlement-metadata"))continue;
                blueprints.put(key,BuildingBlueprint.read(maps.resolve("blueprints/"+key+".json")));
                brush.getItems().add("Building: "+key);
            }
        } catch(Exception ex){status.setText(ex.getMessage());}
        var terrain=new TilePane(4,4);
        terrain.setPrefColumns(2);
        terrain.setPrefWidth(190);
        var group=new ToggleGroup();
        var placements=new ListView<String>();
        var npcs=new ListView<String>();
        for(String name:TILES){
            var tile=new ToggleButton((TownFiles.cliff(Terrain.valueOf(name))?"Cliff ":"")+name.toLowerCase(Locale.ROOT).replace('_',' '),new ImageView(ground.sample(Terrain.valueOf(name))));
            tile.setToggleGroup(group);
            tile.setOnAction(e->{placements.getSelectionModel().clearSelection();npcs.getSelectionModel().clearSelection();tile.setSelected(true);brush.setValue(name);});
            terrain.getChildren().add(tile);
            if(name.equals("GRASS"))tile.setSelected(true);
        }
        var elevations=new HBox(4);
        for(int height=0;height<=TownFiles.MAX_ELEVATION;height++){
            String value=ELEVATION+height;
            var button=new ToggleButton(Integer.toString(height));
            button.setAccessibleText(value);
            button.setTooltip(new Tooltip(value));
            button.setToggleGroup(group);
            button.setOnAction(e->{
                placements.getSelectionModel().clearSelection();
                npcs.getSelectionModel().clearSelection();
                button.setSelected(true);
                brush.setValue(value);
            });
            elevations.getChildren().add(button);
        }
        var stairs=new HBox(4);
        for(var direction:art.TerrainStair.values()){
            String value=STAIRS+direction.name();
            var button=new ToggleButton(direction.name().substring(0,1));
            button.setTooltip(new Tooltip("Stairs uphill "+direction.name().toLowerCase(Locale.ROOT)));
            button.setToggleGroup(group);
            button.setOnAction(e->{
                placements.getSelectionModel().clearSelection();
                npcs.getSelectionModel().clearSelection();
                button.setSelected(true);
                brush.setValue(value);
            });
            stairs.getChildren().add(button);
        }
        brush.getItems().addAll(assets.brushes.keySet());
        var search=new TextField();search.setPromptText("Find an asset");
        var filtered=new javafx.collections.transformation.FilteredList<>(brush.getItems());
        placements.setItems(filtered);
        search.textProperty().addListener((o,a,b)->filtered.setPredicate(
                value->value.toLowerCase(Locale.ROOT).contains(b.strip().toLowerCase(Locale.ROOT))));
        placements.setCellFactory(list->new ListCell<>(){
            @Override protected void updateItem(String item,boolean empty){
                super.updateItem(item,empty);setText(empty?null:item);setGraphic(null);
                var entry=assets.brushes.get(item);
                if(!empty && entry!=null){
                    var icon=new ImageView(assets.stamp(entry).image());icon.setFitWidth(30);icon.setFitHeight(30);
                    icon.setPreserveRatio(true);setGraphic(icon);
                }
            }
        });
        placements.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            if(b!=null){npcs.getSelectionModel().clearSelection();brush.setValue(b);group.selectToggle(null);}
        });
        brush.setValue("GRASS");
        var npcProfiles=new HashMap<String,Properties>();
        Action refreshNpcs=()->{
            String selected=npcs.getSelectionModel().getSelectedItem();
            npcProfiles.clear();
            for(String key:ids("characters",".properties")){
                try{
                    npcProfiles.put(key,TownFiles.read(TownFiles.path(maps,"characters",key)));
                }catch(java.io.IOException | IllegalArgumentException ex){status.setText("Could not read NPC "+key);}
            }
            npcs.getItems().setAll(npcProfiles.keySet().stream().sorted().toList());
            if(npcProfiles.containsKey(selected))npcs.getSelectionModel().select(selected);
        };
        npcs.setPlaceholder(new Label("Save a profile in Character Creator."));
        npcs.setCellFactory(list->new ListCell<>(){
            @Override protected void updateItem(String key,boolean empty){
                super.updateItem(key,empty);
                var profile=npcProfiles.get(key);
                setText(empty || profile==null?null:profile.getProperty("name",key)+" · "+key);
            }
        });
        npcs.getSelectionModel().selectedItemProperty().addListener((o,a,b)->{
            if(b!=null){
                placements.getSelectionModel().clearSelection();
                group.selectToggle(null);
                brush.setValue("NPC: "+b);
            }
        });
        var npcTab=new Tab("NPCs",new VBox(8,button("Refresh characters",refreshNpcs),npcs));
        npcTab.setOnSelectionChanged(event->{
            if(npcTab.isSelected()){
                try{refreshNpcs.run();}catch(Exception ex){status.setText(ex.getMessage());}
            }
        });
        var assetsTab=new Tab("Terrain & assets",new VBox(8,new Label("Terrain"),terrain,
                new Label("Elevation"),elevations,new Label("Stairs uphill"),stairs,new Label("Objects and buildings"),search,placements));
        var palette=new TabPane(assetsTab,npcTab);
        palette.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        palette.setPadding(new javafx.geometry.Insets(8));
        palette.setPrefWidth(260);
        VBox.setVgrow(placements,Priority.ALWAYS);
        VBox.setVgrow(npcs,Priority.ALWAYS);
        tool.getItems().setAll(Tool.values());tool.setValue(Tool.Brush);
        grid.setSelected(true);grid.setOnAction(e->drawMap());
        var zoom=new ComboBox<Integer>();zoom.getItems().addAll(12,24,36,48);zoom.setValue(cellSize);
        zoom.setOnAction(e->{cellSize=zoom.getValue();cursor.setVisible(false);drawMap();});
        var undoButton=button("Undo",()->history(undo,redo));
        var redoButton=button("Redo",()->history(redo,undo));
        cursor.setFill(Color.color(1,1,1,.15));cursor.setStroke(Color.WHITE);cursor.setMouseTransparent(true);
        cursor.setVisible(false);
        map.setOnMouseMoved(e->outline(point(e),point(e)));
        map.setOnMouseExited(e->cursor.setVisible(false));
        map.setOnMousePressed(e->{
            start=last=point(e);before=(Properties)data.clone();
            erase=e.getButton()==MouseButton.SECONDARY || tool.getValue()==Tool.Eraser;
            if(erase || !terrainBrush() || tool.getValue()==Tool.Brush || stairBrush() && tool.getValue()==Tool.Fill)apply(last);
            else if(tool.getValue()==Tool.Fill)fill(last);
            outline(start,start);drawMap();
        });
        map.setOnMouseDragged(e->{
            if(start==null)return;
            Point end=point(e);
            if((terrainBrush() || assets.brushes.containsKey(brush.getValue())) && (erase || tool.getValue()==Tool.Brush))line(last,end);
            last=end;
            outline(rectangleStroke()?start:end,end);drawMap();
        });
        map.setOnMouseReleased(e->{
            if(start==null)return;
            Point end=point(e);
            if(rectangleStroke()){
                for(int y=Math.min(start.y,end.y);y<=Math.max(start.y,end.y);y++)
                    for(int x=Math.min(start.x,end.x);x<=Math.max(start.x,end.x);x++)apply(new Point(x,y));
            }else if((terrainBrush() || assets.brushes.containsKey(brush.getValue())) && (erase || tool.getValue()==Tool.Brush))line(last,end);
            if(!before.equals(data)){undo.push(before);if(undo.size()>100)undo.removeLast();redo.clear();}
            before=null;start=last=null;outline(end,end);drawMap();
        });
        drawMap();
        var scroll=new ScrollPane(new javafx.scene.Group(map,cursor));scroll.setPrefViewportHeight(480);scroll.setPrefViewportWidth(690);
        var fileBar=files("towns",()->{},()->{undo.clear();redo.clear();ground.invalidate();drawMap();});
        var modes=new HBox(8,button("Use this town in procedural worlds",()->{
            var path=TownFiles.path(maps,"towns",id.getText());
            TownFiles.save(path,data);
            var active=new Properties();active.setProperty("town",id.getText());
            TownFiles.save(maps.resolve("procedural-town.properties"),active);
            refreshMode();status.setText("Restart the game to apply to new worlds.");
        }),button("Use normal generated towns",()->{
            Files.deleteIfExists(maps.resolve("procedural-town.properties"));
            refreshMode();status.setText("Restart the game to apply to new worlds.");
        }),generation);
        refreshMode();
        var controls=new HBox(8,tool,undoButton,redoButton,grid,new Label("Tile zoom (px)"),zoom,coords);
        var root=new BorderPane(scroll,new VBox(6,fileBar,modes,controls),null,status,palette);
        show("Town editor",root);
        window.getScene().getAccelerators().put(new KeyCodeCombination(KeyCode.Z,KeyCombination.SHORTCUT_DOWN),()->history(undo,redo));
        window.getScene().getAccelerators().put(new KeyCodeCombination(KeyCode.Z,KeyCombination.SHORTCUT_DOWN,KeyCombination.SHIFT_DOWN),()->history(redo,undo));
    }
    private void refreshMode(){
        var path=maps.resolve("procedural-town.properties");
        try{generation.setText(Files.exists(path)?"Selected town: "+TownFiles.read(path).getProperty("town"):"Normal generated towns selected");}
        catch(Exception ex){status.setText(ex.getMessage());}
    }
    private boolean rectangleStroke(){return terrainBrush() && !erase && tool.getValue()==Tool.Rectangle;}
    private Point point(MouseEvent e){
        return new Point(Math.clamp((int)e.getX()/cellSize,0,TownGround.SIZE-1),Math.clamp((int)e.getY()/cellSize,0,TownGround.SIZE-1));
    }
    private void outline(Point a,Point b){
        cursor.setVisible(true);coords.setText(b.x+", "+b.y+" · Elevation "+ground.elevation(b.x,b.y));
        cursor.setX(Math.min(a.x,b.x)*cellSize+.5);cursor.setY(Math.min(a.y,b.y)*cellSize+.5);
        var bp=blueprints.get(brush.getValue().replaceFirst("^Building: ",""));
        cursor.setWidth((bp==null?Math.abs(a.x-b.x)+1:bp.width())*cellSize-1);
        cursor.setHeight((bp==null?Math.abs(a.y-b.y)+1:bp.height())*cellSize-1);
    }
    private void history(Deque<Properties> from,Deque<Properties> to){
        if(from.isEmpty() || start!=null)return;
        to.push((Properties)data.clone());data.clear();data.putAll(from.pop());
        ground.invalidate();drawMap();
    }
    private void apply(Point p){
        if(stairBrush()){
            String key="stair."+p.x+"."+p.y;
            if(erase)data.remove(key);
            else data.setProperty(key,brush.getValue().substring(STAIRS.length()));
            ground.changed(p.x,p.y);
        }else if(elevationBrush()){
            int height=erase?0:selectedElevation();
            String key="height."+p.x+"."+p.y;
            if(height==0)data.remove(key);else data.setProperty(key,Integer.toString(height));
            ground.changed(p.x,p.y);
        }else if(terrainBrush()){
            String key="tile."+p.x+"."+p.y;
            if(erase || brush.getValue().equals("GRASS"))data.remove(key);else data.setProperty(key,brush.getValue());
            ground.changed(p.x,p.y);
        }else paint(p.x,p.y);
    }
    private void line(Point a,Point b){
        int steps=Math.max(Math.abs(b.x-a.x),Math.abs(b.y-a.y));
        for(int i=1;i<=steps;i++)apply(new Point(a.x+Math.round((b.x-a.x)*i/(float)steps),a.y+Math.round((b.y-a.y)*i/(float)steps)));
    }
    private void fill(Point seed){
        var source=ground.terrain(seed.x,seed.y);
        boolean heightBrush=elevationBrush();
        int height=ground.elevation(seed.x,seed.y);
        if(heightBrush ? height==selectedElevation() : source.name().equals(brush.getValue()))return;
        var queue=new ArrayDeque<Point>();queue.add(seed);
        while(!queue.isEmpty()){
            var p=queue.remove();
            if(p.x<0||p.y<0||p.x>=TownGround.SIZE||p.y>=TownGround.SIZE)continue;
            if(heightBrush ? ground.elevation(p.x,p.y)!=height : ground.terrain(p.x,p.y)!=source)continue;
            apply(p);queue.add(new Point(p.x-1,p.y));queue.add(new Point(p.x+1,p.y));
            queue.add(new Point(p.x,p.y-1));queue.add(new Point(p.x,p.y+1));
        }
    }
    private java.awt.Rectangle bounds(String key){
        var at=key.split("\\.");int x=Integer.parseInt(at[1]),y=Integer.parseInt(at[2]);
        var b=key.startsWith("building.")?blueprints.get(data.getProperty(key)):null;
        int width=b==null?1:b.width();
        if(key.startsWith("structure.") && data.getProperty(key).equals("palisade_gate"))width=2;
        return new java.awt.Rectangle(x,y,width,b==null?1:b.height());
    }
    private List<String> placements(){return data.stringPropertyNames().stream()
            .filter(k->k.matches("(building|npc|scenery|floor|structure|furniture|meadow|station|resource)\\..+")).sorted(Comparator.comparingInt((String k)->k.startsWith("floor.")?0:k.startsWith("npc.")?2:1)
                    .thenComparingInt(k->bounds(k).y).thenComparing(k->k)).toList();}
    private void paint(int x,int y){
        if(x<0||y<0||x>=60||y>=60)return;
        String tool=brush.getValue(),at=x+"."+y;
        var asset=assets.brushes.get(tool);
        if(erase && asset!=null){
            if(asset.layer().equals("structure") && "palisade_gate".equals(data.getProperty("structure."+(x-1)+"."+y)))
                data.remove("structure."+(x-1)+"."+y);
            else data.remove(asset.layer()+"."+at);
        }
        else if(erase || tool.equals("Erase placement"))placements().stream().filter(k->bounds(k).contains(x,y)).forEach(data::remove);
        else if(tool.equals("Player spawn")){data.setProperty("spawnX",""+x);data.setProperty("spawnY",""+y);}
        else if(asset!=null){
            if(asset.id().equals("palisade_gate") && x+1>=TownGround.SIZE){status.setText("Gate needs two tiles");return;}
            if(asset.layer().equals("structure")){
                if("palisade_gate".equals(data.getProperty("structure."+(x-1)+"."+y)))return;
                if(asset.id().equals("palisade_gate") && data.containsKey("structure."+(x+1)+"."+y))return;
            }
            data.setProperty(asset.layer()+"."+at,asset.id());
        }
        else if(tool.contains(": ")){
            String name=tool.substring(tool.indexOf(": ")+2);boolean npc=tool.startsWith("NPC:");
            var b=npc?null:blueprints.get(name);
            var box=new java.awt.Rectangle(x,y,npc?1:b.width(),npc?1:b.height());
            if(x+box.width>60||y+box.height>60){status.setText("Outside town");return;}
            for(String k:placements())if((!npc&&k.startsWith("building.")||npc&&k.startsWith("npc."))&&bounds(k).intersects(box)){
                status.setText("Placement overlaps another "+(npc?"NPC":"building"));return;}
            if(npc&&placements().stream().filter(k->k.startsWith("npc.")).count()>=10){status.setText("Town NPC limit is 10");return;}
            data.setProperty((npc?"npc.":"building.")+at,name);
        } else data.setProperty("tile."+at,tool);
    }
    private void drawMap(){
        int size=TownGround.SIZE*cellSize;
        if(map.getWidth()!=size){map.setWidth(size);map.setHeight(size);}
        var g=map.getGraphicsContext2D();ground.update();
        g.drawImage(ground.image,0,0,size,size);
        if(grid.isSelected()){
            g.setStroke(Color.color(.15,.15,.15,.28));g.beginPath();
            for(int n=0;n<size;n+=cellSize){g.moveTo(n+.5,0);g.lineTo(n+.5,size);g.moveTo(0,n+.5);g.lineTo(size,n+.5);}
            g.stroke();
        }
        g.save();g.scale(cellSize/12.0,cellSize/12.0);
        for(String k:placements()){
            var r=bounds(k);boolean npc=k.startsWith("npc.");
            String layer=k.substring(0,k.indexOf('.'));
            if(!npc && !layer.equals("building")){
                String name=data.getProperty(k);
                drawStamp(g,new TownAssets.Entry(layer,name),r.x,r.y);
                if(name.equals("palisade_gate"))drawStamp(g,new TownAssets.Entry(layer,"palisade_gate_tail"),r.x+1,r.y);
                continue;
            }
            if(!npc && blueprints.containsKey(data.getProperty(k))){
                String name=data.getProperty(k);
                var image=stamps.computeIfAbsent(name,n->{
                    var b=blueprints.get(n);
                    return SwingFXUtils.toFXImage(new building.BuildingRenderer(b.layout(),24,textures).image(b.width(),b.height()),null);
                });
                g.drawImage(image,r.x*12,r.y*12-18,image.getWidth()/2,image.getHeight()/2);
                continue;
            }
            g.setFill(npc?Color.DARKORCHID:Color.BURLYWOOD);g.fillRect(r.x*12,r.y*12,r.width*12,r.height*12);
            g.setFill(Color.BLACK);g.fillText(data.getProperty(k),r.x*12+1,r.y*12+10);
        }
        g.setFill(Color.GOLD);g.fillOval(Integer.parseInt(data.getProperty("spawnX","25"))*12,Integer.parseInt(data.getProperty("spawnY","28"))*12,11,11);
        g.restore();
    }
    private void drawStamp(javafx.scene.canvas.GraphicsContext g,TownAssets.Entry entry,int x,int y){
        var stamp=assets.mapStamp(entry,data,x,y);
        g.drawImage(stamp.image(),x*12+stamp.x()/4.0,y*12+stamp.y()/4.0,
                stamp.image().getWidth()/4,stamp.image().getHeight()/4);
    }
}
