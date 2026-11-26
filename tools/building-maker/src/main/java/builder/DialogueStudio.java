package builder;

import authoring.CharacterDialogue;
import java.util.*;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/** A node and branch editor backed by the same embedded data the game reads. */
final class DialogueStudio {
    private final Properties profile;
    private final ListView<String> nodes=new ListView<>();
    private final ListView<String> extraStarts=new ListView<>();
    private final Map<String,TextInputControl> inputs=new LinkedHashMap<>();
    private final TextField nodeId=new TextField();
    private final TextField start=new TextField();
    private final ComboBox<CharacterDialogue.Action> action=new ComboBox<>();
    private final ComboBox<String> cast=new ComboBox<>();
    private final Label feedback=new Label();
    private final VBox form=new VBox(10);
    private final GridPane quest=new GridPane();
    private final BorderPane root=new BorderPane();
    private String selected;

    DialogueStudio(Properties profile){
        this.profile=profile;
        nodeId.setPromptText("New node ID");
        start.setPromptText("Start node ID");
        var add=new Button("Add node");
        add.setOnAction(e->edit(this::add));
        var remove=new Button("Remove node");
        remove.setOnAction(e->edit(this::remove));
        var makeStart=new Button("Set as start");
        makeStart.setOnAction(e->{
            if(selected!=null){
                start.setText(selected);
                extraStarts.getItems().remove(selected);
            }
        });
        var addOpening=new Button("Add selected node");
        addOpening.setOnAction(e->{
            if(selected!=null && !selected.equals(start.getText().strip())
                    && !extraStarts.getItems().contains(selected))extraStarts.getItems().add(selected);
        });
        var removeOpening=new Button("Remove");
        removeOpening.setOnAction(e->extraStarts.getItems().remove(extraStarts.getSelectionModel().getSelectedItem()));
        var rotationHelp=new Label("Use one opening node per conversation. The NPC switches after each talk.");
        rotationHelp.setWrapText(true);
        extraStarts.setPrefHeight(85);
        extraStarts.setPlaceholder(new Label("No extra conversations"));
        var sidebar=new VBox(8,new Label("Conversation nodes"),nodes,nodeId,add,
                new HBox(6,remove,makeStart),new Label("Default start"),start,
                new Label("Conversation rotation"),rotationHelp,extraStarts,new HBox(6,addOpening,removeOpening));
        sidebar.setPrefWidth(215);
        sidebar.setPadding(new Insets(10));
        VBox.setVgrow(nodes,Priority.ALWAYS);
        nodes.getSelectionModel().selectedItemProperty().addListener((o,old,id)->{
            storeNode();showNode(id);
        });

        var speaker=text("speaker");
        speaker.setPromptText("Blank uses this character");
        cast.setPromptText("Choose speaker");
        cast.getSelectionModel().selectedItemProperty().addListener((o,old,value)->{
            if(value==null)return;
            speaker.setText(value.equals("This character")?"":value);
            javafx.application.Platform.runLater(()->cast.getSelectionModel().clearSelection());
        });
        var line=new TextArea();line.setWrapText(true);line.setPrefRowCount(5);
        inputs.put("text",line);
        var next=text("next");
        next.setPromptText("Node ID or blank to end");
        var branches=new GridPane();branches.setHgap(8);branches.setVgap(6);
        branches.addRow(0,new Label("Choice"),new Label("Player response"),new Label("Destination node"));
        for(int i=1;i<=3;i++){
            TextField reply=text("choice"+i),target=text("target"+i);
            GridPane.setHgrow(reply,Priority.ALWAYS);
            branches.addRow(i,new Label(Integer.toString(i)),reply,target);
        }
        action.getItems().setAll(CharacterDialogue.Action.values());
        action.setValue(CharacterDialogue.Action.NONE);
        action.valueProperty().addListener((o,old,value)->updateQuestFields());
        quest.setHgap(8);quest.setVgap(6);
        quest.addRow(0,new Label("Quest ID"),text("quest"));
        quest.addRow(1,new Label("Required item ID"),text("item"),new Label("Count"),text("amount"));
        quest.addRow(2,new Label("Reward item ID"),text("reward"),new Label("Count"),text("rewardAmount"));
        quest.addRow(3,new Label("Unavailable destination"),text("unavailable"));
        ((TextField)inputs.get("item")).setPromptText("IRON_ORE");
        ((TextField)inputs.get("reward")).setPromptText("Optional");
        ((TextField)inputs.get("unavailable")).setPromptText("Node ID");
        var help=new Label("Use @player for the player or @character_id for another NPC. You can also type a speaker name.");
        help.setWrapText(true);
        form.getChildren().addAll(new Label("Speaker"),new HBox(8,speaker,cast),help,new Label("Dialogue"),line,
                new Label("Continue to"),next,branches,new Label("Quest action"),action,quest);
        feedback.setWrapText(true);
        root.setLeft(sidebar);root.setCenter(CharacterStudio.scroll(form));root.setBottom(feedback);
        showNode(null);
    }

    Region view(){return root;}

    void speakers(Collection<String> ids){
        cast.getItems().setAll("This character","@player");
        for(String id:ids)cast.getItems().add("@"+id);
    }

    void load(){
        // Clear the prior selection before the list changes, without writing it into the new profile.
        selected=null;
        nodes.getSelectionModel().clearSelection();
        if(!profile.containsKey("dialogue.start") && profile.containsKey("greeting"))importLegacy();
        String list=profile.getProperty("dialogue.nodes","");
        nodes.getItems().clear();
        if(!list.isBlank())nodes.getItems().setAll(list.split(","));
        start.setText(profile.getProperty("dialogue.start",""));
        extraStarts.getItems().setAll(CharacterDialogue.additionalStarts(profile));
        feedback.setText("");
        if(!nodes.getItems().isEmpty())nodes.getSelectionModel().selectFirst();
        else showNode(null);
    }

    void store(){
        storeNode();
        profile.remove("dialogue.dailyStarts");
        if(nodes.getItems().isEmpty()){
            profile.remove("dialogue.start");
            profile.remove("dialogue.nodes");
            profile.remove("dialogue.conversationStarts");
        }else{
            profile.setProperty("dialogue.start",start.getText().strip());
            profile.setProperty("dialogue.nodes",String.join(",",nodes.getItems()));
            var extras=extraStarts.getItems().stream().filter(id->!id.equals(start.getText().strip())).toList();
            if(extras.isEmpty())profile.remove("dialogue.conversationStarts");
            else profile.setProperty("dialogue.conversationStarts",String.join(",",extras));
        }
    }

    private void add(){
        String id=nodeId.getText().strip();
        CharacterDialogue.requireId(id,"node");
        if(nodes.getItems().contains(id))throw new IllegalArgumentException("That node already exists");
        nodes.getItems().add(id);
        nodeId.clear();
        if(nodes.getItems().size()==1)start.setText(id);
        nodes.getSelectionModel().select(id);
    }

    private void remove(){
        if(selected==null)return;
        String id=selected;
        selected=null;
        nodes.getSelectionModel().clearSelection();
        nodes.getItems().remove(id);
        extraStarts.getItems().remove(id);
        profile.stringPropertyNames().stream().filter(key->key.startsWith(prefix(id))).toList().forEach(profile::remove);
        if(start.getText().equals(id))start.setText(nodes.getItems().isEmpty()?"":nodes.getItems().getFirst());
        if(!nodes.getItems().isEmpty())nodes.getSelectionModel().selectFirst();
    }

    private void showNode(String id){
        selected=id;
        form.setDisable(id==null);
        String key=prefix(id);
        inputs.forEach((field,control)->control.setText(profile.getProperty(key+field,
                field.equals("amount") || field.equals("rewardAmount")?"1":"")));
        action.setValue(CharacterDialogue.Action.valueOf(profile.getProperty(key+"action","NONE")));
        updateQuestFields();
    }

    private void storeNode(){
        if(selected==null)return;
        String key=prefix(selected);
        inputs.forEach((field,control)->profile.setProperty(key+field,control.getText()));
        profile.setProperty(key+"action",action.getValue().name());
    }

    private void updateQuestFields(){
        boolean enabled=action.getValue()!=CharacterDialogue.Action.NONE;
        boolean turnIn=action.getValue()==CharacterDialogue.Action.TURN_IN;
        quest.setVisible(enabled);quest.setManaged(enabled);
        for(var child:quest.getChildren()){
            boolean shown=turnIn || GridPane.getRowIndex(child)==0;
            child.setVisible(shown);child.setManaged(shown);
        }
    }

    private TextField text(String key){
        var field=new TextField();inputs.put(key,field);return field;
    }

    private static String prefix(String node){return "dialogue."+node+".";}

    private void importLegacy(){
        var ids=new ArrayList<String>();ids.add("greeting");
        profile.setProperty("dialogue.start","greeting");
        profile.setProperty("dialogue.greeting.text",profile.getProperty("greeting","Hello."));
        for(int i=1;i<=3;i++){
            String label=profile.getProperty("choice"+i,""), reply=profile.getProperty("reply"+i,"");
            if(label.isBlank() || reply.isBlank())continue;
            String id="reply"+i;ids.add(id);
            profile.setProperty("dialogue.greeting.choice"+i,label);
            profile.setProperty("dialogue.greeting.target"+i,id);
            profile.setProperty(prefix(id)+"text",reply);
        }
        profile.setProperty("dialogue.nodes",String.join(",",ids));
        profile.remove("greeting");
        for(int i=1;i<=3;i++){profile.remove("choice"+i);profile.remove("reply"+i);}
    }

    private void edit(Runnable action){
        try{action.run();feedback.setText("");}
        catch(IllegalArgumentException e){feedback.setText(e.getMessage());}
    }
}
