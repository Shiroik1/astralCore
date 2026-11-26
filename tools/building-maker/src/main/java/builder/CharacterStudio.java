package builder;

import art.*;
import authoring.*;
import java.nio.file.*;
import java.util.*;
import javafx.embed.swing.SwingFXUtils;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;

/** Saves reusable character profiles in the same directory used by the town editor. */
final class CharacterStudio {
    private final Path maps;
    private final Properties profile=new Properties();
    private final TextField id=new TextField("villager"), name=new TextField("Villager");
    private final Label status=new Label();
    private final ImageView portrait=new ImageView();
    private CharacterArt.Dir direction=CharacterArt.Dir.DOWN;
    private final VBox appearance=new VBox(12), equipment=new VBox(12);
    private final DialogueStudio dialogue;
    private final CharacterServiceStudio services;

    CharacterStudio(Path project){
        maps=project.resolve("maps");
        dialogue=new DialogueStudio(profile);
        services=new CharacterServiceStudio(profile);
    }

    void show(){
        var saved=new ComboBox<String>();
        saved.setPromptText("Saved characters");
        var open=new Button("Open");
        var save=new Button("Save character");
        refreshFiles(saved);
        open.setOnAction(event->run(()->{
            String selected=saved.getValue()==null?id.getText().strip():saved.getValue();
            var loaded=TownFiles.read(TownFiles.path(maps,"characters",selected));
            profile.clear();profile.putAll(loaded);
            id.setText(selected);name.setText(profile.getProperty("name",selected));
            rebuild();status.setText("Opened "+selected);
        }));
        save.setOnAction(event->run(()->{
            String key=id.getText().strip();
            if(name.getText().isBlank())throw new IllegalArgumentException("Enter a character name");
            profile.setProperty("name",name.getText().strip());
            dialogue.store();
            services.store();
            CharacterDialogue.read(profile);
            TownFiles.look(profile);
            TownFiles.save(TownFiles.path(maps,"characters",key),profile);
            refreshFiles(saved);
            status.setText("Saved "+key);
        }));

        var views=new HBox(5);
        var directionGroup=new ToggleGroup();
        for(var view:CharacterArt.Dir.values()){
            var button=new ToggleButton(title(view.name()));
            button.setToggleGroup(directionGroup);
            button.setSelected(view==direction);
            button.setOnAction(event->{button.setSelected(true);direction=view;render();});
            views.getChildren().add(button);
        }
        var identity=new VBox(8,new Label("Character ID"),id,new Label("Display name"),name);
        var preview=new VBox(12,portrait,views,identity);
        preview.getStyleClass().add("preview");
        preview.setPrefWidth(265);

        var tabs=new TabPane(new Tab("Appearance",scroll(appearance)),
                new Tab("Equipment",scroll(equipment)),new Tab("Dialogue & quests",dialogue.view()),
                new Tab("Services",services.view()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        var toolbar=new HBox(8,saved,open,save);
        var root=new BorderPane(tabs,toolbar,preview,status,null);
        root.getStyleClass().add("creator");
        root.setPadding(new Insets(14));
        BorderPane.setMargin(tabs,new Insets(12,12,12,0));
        BorderPane.setMargin(preview,new Insets(12,0,12,0));
        status.setWrapText(true);

        rebuild();
        var stage=new Stage();
        stage.setTitle("Character Creator");
        var scene=new Scene(root,1060,740);
        scene.getStylesheets().add(CharacterStudio.class.getResource("character-creator.css").toExternalForm());
        stage.setScene(scene);
        stage.show();
    }

    private void rebuildAppearance(){
        appearance.getChildren().clear();
        var genders=new FlowPane(6,6);
        for(var gender:TownFiles.Gender.values()){
            var choice=card("gender",gender.name(),title(gender.name()),"MALE");
            choice.setOnAction(event->{
                profile.setProperty("gender",gender.name());
                choice.setSelected(true);
                rebuildAppearance();
                render();
            });
            genders.getChildren().add(choice);
        }
        section(appearance,"Gender",genders);
        styles("hair","Hair",Hairstyles.NAMES);
        swatches("hairColor","Hair color");
        styles("eyes","Eyes",FaceArt.EYES);
        swatches("eyeColor","Eye color");
        styles("mustache","Mustache",FaceArt.MUSTACHES);
        swatches("mustacheColor","Mustache color");
        styles("beard","Beard",FaceArt.BEARDS);
        swatches("beardColor","Beard color");
        var themes=CharacterOutfit.Theme.values();
        var themeCards=new FlowPane(6,6);
        for(var theme:themes)themeCards.getChildren().add(card("outfit",theme.name(),title(theme.name()),"LEATHER"));
        section(appearance,"Base outfit",themeCards);
        var customColors=new HBox(14,picker("skin","Skin","#FBDDC6"),picker("top","Top","#9E8984"),picker("pants","Pants","#675F71"));
        section(appearance,"Custom colors",customColors);
    }

    private void rebuild(){
        rebuildAppearance();
        equipment.getChildren().clear();
        var bySlot=new LinkedHashMap<String,List<CharacterEquipment.Entry>>();
        for(String slot:List.of("WEAPON","SHIELD","HEADPIECE","TORSO","PANTS","BOOTS","GLOVES","CLOAK"))
            bySlot.put(slot,new ArrayList<>());
        for(var item:CharacterEquipment.all())if(bySlot.containsKey(item.slot()))bySlot.get(item.slot()).add(item);
        var slotTabs=new TabPane();
        slotTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        for(var entry:bySlot.entrySet()){
            String key="equipment."+entry.getKey();
            var cards=new FlowPane(6,6);
            var search=new TextField();
            search.setPromptText("Search "+title(entry.getKey()).toLowerCase(Locale.ROOT));
            var options=new LinkedHashMap<String,ToggleButton>();
            options.put("Base outfit",card(key,null,"Base outfit",null));
            options.put("Empty",card(key,"","Empty",null));
            var designs=new LinkedHashMap<String,List<CharacterEquipment.Entry>>();
            for(var item:entry.getValue())designs.computeIfAbsent(item.design()==null?item.name():item.design(),
                    ignored->new ArrayList<>()).add(item);
            var colors=new FlowPane(5,5);
            var colorRow=new VBox(5,new Label("Equipment color"),colors);
            colorRow.setVisible(false);colorRow.setManaged(false);
            options.values().forEach(button->button.setOnAction(event->{
                profile.remove(key);
                if(button.getText().equals("Empty"))profile.setProperty(key,"");
                button.setSelected(true);
                colorRow.setVisible(false);colorRow.setManaged(false);
                render();
            }));
            for(var design:designs.entrySet()){
                var variants=design.getValue();
                var chosen=variants.stream().filter(item->item.id().equals(profile.getProperty(key))).findFirst()
                        .orElse(variants.getFirst());
                var designCard=card(key,chosen.id(),design.getKey(),null);
                options.put(design.getKey(),designCard);
                designCard.setOnAction(event->{
                    if(variants.stream().noneMatch(item->item.id().equals(profile.getProperty(key))))
                        profile.setProperty(key,variants.getFirst().id());
                    designCard.setSelected(true);
                    colors.getChildren().clear();
                    var colorGroup=new ToggleGroup();
                    for(var item:variants){
                        var button=option(key,item.id(),item.name(),null);
                        if(!item.color().isBlank())
                            button.setGraphic(new javafx.scene.shape.Rectangle(22,22,Color.web(item.color())));
                        else button.setText(item.name());
                        button.setOnAction(change->{
                            profile.setProperty(key,item.id());
                            button.setSelected(true);
                            setCardImage(designCard,key,item.id());
                            render();
                        });
                        button.setToggleGroup(colorGroup);
                        colors.getChildren().add(button);
                    }
                    setCardImage(designCard,key,profile.getProperty(key));
                    colorRow.setVisible(variants.size()>1);colorRow.setManaged(variants.size()>1);
                    render();
                });
            }
            var group=new ToggleGroup();
            var selected=options.values().stream().filter(ToggleButton::isSelected).findFirst().orElse(null);
            for(var button:options.values())button.setToggleGroup(group);
            group.selectToggle(selected);
            cards.getChildren().setAll(options.values());
            if(selected!=null && designs.containsKey(selected.getText()))selected.getOnAction().handle(null);
            search.textProperty().addListener((observable,old,value)->cards.getChildren().setAll(options.entrySet()
                    .stream().filter(e->e.getKey().toLowerCase(Locale.ROOT).contains(value.strip().toLowerCase(Locale.ROOT)))
                    .map(Map.Entry::getValue).toList()));
            slotTabs.getTabs().add(new Tab(title(entry.getKey()),new VBox(8,search,cards,colorRow)));
        }
        equipment.getChildren().add(slotTabs);
        dialogue.load();
        services.load();
        render();
    }

    private VBox picker(String key,String label,String fallback){
        var picker=new ColorPicker(Color.web(profile.getProperty(key,fallback)));
        picker.setOnAction(event->{
            Color c=picker.getValue();
            profile.setProperty(key,String.format("#%02X%02X%02X",Math.round(c.getRed()*255),
                    Math.round(c.getGreen()*255),Math.round(c.getBlue()*255)));
            render();
        });
        return new VBox(4,new Label(label),picker);
    }

    private void styles(String key,String label,String[] names){
        var cards=new FlowPane(6,6);
        for(int i=0;i<names.length;i++)cards.getChildren().add(card(key,Integer.toString(i),names[i],key.equals("hair")?Integer.toString(TownFiles.gender(profile).defaultHair):"0"));
        section(appearance,label,cards);
    }

    private void swatches(String key,String label){
        var colors=new FlowPane(5,5);
        for(int i=0;i<Hairstyles.COLORS.length;i++){
            var color=Hairstyles.COLORS[i];
            String value=Integer.toString(i);
            var button=option(key,value,Hairstyles.COLOR_NAMES[i],"0");
            var swatch=new javafx.scene.shape.Rectangle(20,20,Color.rgb(color.getRed(),color.getGreen(),color.getBlue()));
            swatch.setArcWidth(5);swatch.setArcHeight(5);
            button.setGraphic(swatch);
            colors.getChildren().add(button);
        }
        section(appearance,label,colors);
    }

    private static void section(VBox parent,String name,FlowPane options){
        var group=new ToggleGroup();
        for(var child:options.getChildren())if(child instanceof ToggleButton button){
            boolean selected=button.isSelected();
            button.setToggleGroup(group);
            if(selected)group.selectToggle(button);
        }
        section(parent,name,(Region)options);
    }

    private static void section(VBox parent,String name,Region options){
        var label=new Label(name);
        label.getStyleClass().add("section-title");
        parent.getChildren().add(new VBox(6,label,options));
    }

    private ToggleButton card(String key,String value,String label,String fallback){
        var button=option(key,value,label,fallback);
        setCardImage(button,key,value);
        button.setText(label);
        button.setContentDisplay(ContentDisplay.TOP);
        button.setWrapText(true);
        button.setPrefWidth(118);
        button.getStyleClass().add("option-card");
        return button;
    }

    private void setCardImage(ToggleButton button,String key,String value){
        var variant=new Properties();variant.putAll(profile);
        if(value==null)variant.remove(key);else variant.setProperty(key,value);
        if(!key.startsWith("equipment.")){
            variant.stringPropertyNames().stream().filter(k->k.startsWith("equipment.")).toList().forEach(variant::remove);
            // Use the same reference face and hair across these comparison thumbnails.
            if(key.equals("gender"))variant.remove("hair");
            else if(!key.equals("hair"))variant.setProperty("hair","0");
        }
        int size=key.startsWith("equipment.")?64:72;
        button.setGraphic(new ImageView(SwingFXUtils.toFXImage(CharacterArt.render(CharacterArt.Dir.DOWN,
                new CharacterArt.Pose(),TownFiles.look(variant),size),null)));
    }

    private ToggleButton option(String key,String value,String label,String fallback){
        var button=new ToggleButton();
        button.setAccessibleText(label);
        button.setTooltip(new Tooltip(label));
        button.setSelected(Objects.equals(value,profile.getProperty(key,fallback)));
        button.setOnAction(event->{
            if(value==null)profile.remove(key);else profile.setProperty(key,value);
            button.setSelected(true);
            render();
        });
        return button;
    }

    private void render(){
        var image=CharacterArt.render(direction,new CharacterArt.Pose(),TownFiles.look(profile),244);
        portrait.setImage(SwingFXUtils.toFXImage(image,null));
    }

    private void refreshFiles(ComboBox<String> saved){
        run(()->{
            Path folder=maps.resolve("characters");
            if(!Files.isDirectory(folder)){
                dialogue.speakers(List.of());
                return;
            }
            try(var paths=Files.list(folder)){
                saved.getItems().setAll(paths.map(p->p.getFileName().toString()).filter(n->n.endsWith(".properties"))
                        .map(n->n.substring(0,n.length()-11)).sorted().toList());
                dialogue.speakers(saved.getItems());
            }
        });
    }

    private interface Action{void run() throws Exception;}
    private void run(Action action){
        try{action.run();}
        catch(Exception e){status.setText(e.getMessage());}
    }

    static ScrollPane scroll(Region content){
        var pane=new ScrollPane(content);pane.setFitToWidth(true);return pane;
    }

    static String title(String text){
        return text.substring(0,1)+text.substring(1).toLowerCase(Locale.ROOT).replace('_',' ');
    }
}
