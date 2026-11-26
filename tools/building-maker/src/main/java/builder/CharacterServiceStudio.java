package builder;

import authoring.CharacterService;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

final class CharacterServiceStudio {
    private final Properties profile;
    private final VBox root=new VBox(12);
    private final ToggleGroup roles=new ToggleGroup();
    private final TextArea rumors=new TextArea(), stock=new TextArea();
    private final TextField restPrice=new TextField();
    private final CheckBox customStock=new CheckBox("Use custom stock");
    private final CheckBox buys=new CheckBox("Buy supported items from players");
    private final CheckBox upgrades=new CheckBox("Offer equipment upgrades");
    private final CheckBox recipes=new CheckBox("Sell crafting recipes");
    private final CheckBox commissions=new CheckBox("Accept crafting commissions");
    private final VBox settings=new VBox(8), inn=new VBox(5), smith=new VBox(5), inventory=new VBox(5);

    CharacterServiceStudio(Properties profile){
        this.profile=profile;
        var roleButtons=new FlowPane(6,6);
        for(var role:CharacterService.Role.values()){
            var button=new ToggleButton(role.label);
            button.setUserData(role);button.setToggleGroup(roles);
            button.setOnAction(e->{button.setSelected(true);update();});
            roleButtons.getChildren().add(button);
        }
        rumors.setWrapText(true);rumors.setPrefRowCount(4);
        rumors.setPromptText("One rumor per line");
        stock.setPrefRowCount(8);
        stock.setPromptText("IRON_ORE 8 10 1");
        var defaults=new Button("Copy default stock");
        defaults.setOnAction(e->copyDefaults());
        inventory.getChildren().addAll(new Label("Item ID, coin price, stock limit, restock days"),
                new Label("Separate the fields with spaces. A stock limit of 0 is unlimited."),stock,defaults);
        customStock.selectedProperty().addListener((o,a,b)->update());
        inn.getChildren().addAll(new Label("Rest price in coins"),restPrice);
        smith.getChildren().addAll(upgrades,recipes,commissions);
        settings.getChildren().addAll(new Label("Rumors"),rumors,inn,buys,smith,customStock,inventory);
        root.getChildren().addAll(new Label("Role"),roleButtons,settings);
    }

    Region view(){return CharacterStudio.scroll(root);}

    void load(){
        var data=CharacterService.read(profile);
        for(var button:roles.getToggles())if(button.getUserData()==data.role())roles.selectToggle(button);
        rumors.setText(profile.getProperty("service.rumors",""));
        stock.setText(profile.getProperty("service.stock",""));
        restPrice.setText(profile.getProperty("service.restPrice","15"));
        customStock.setSelected(data.customStock());
        buys.setSelected(data.buys());
        upgrades.setSelected(data.upgrades());
        recipes.setSelected(data.recipes());
        commissions.setSelected(data.commissions());
        update();
    }

    void store(){
        profile.setProperty("service.role",role().name());
        profile.setProperty("service.rumors",rumors.getText());
        profile.setProperty("service.stock",stock.getText());
        profile.setProperty("service.restPrice",restPrice.getText());
        profile.setProperty("service.customStock",Boolean.toString(customStock.isSelected()));
        profile.setProperty("service.buys",Boolean.toString(buys.isSelected()));
        profile.setProperty("service.upgrades",Boolean.toString(upgrades.isSelected()));
        profile.setProperty("service.recipes",Boolean.toString(recipes.isSelected()));
        profile.setProperty("service.commissions",Boolean.toString(commissions.isSelected()));
        CharacterService.read(profile);
    }

    private CharacterService.Role role(){
        return roles.getSelectedToggle()==null?CharacterService.Role.RESIDENT:
                (CharacterService.Role)roles.getSelectedToggle().getUserData();
    }

    private void update(){
        var role=role();
        visible(settings,role!=CharacterService.Role.RESIDENT);
        visible(inn,role==CharacterService.Role.INNKEEPER);
        visible(buys,role==CharacterService.Role.STORE_OWNER);
        visible(smith,role==CharacterService.Role.BLACKSMITH);
        visible(inventory,customStock.isSelected());
    }

    private static void visible(Region view,boolean show){
        view.setVisible(show);view.setManaged(show);
    }

    private void copyDefaults(){
        try(var in=getClass().getResourceAsStream("/village/services.json")){
            var data=(Map<?,?>)main.MiniJson.parse(new String(in.readAllBytes(),StandardCharsets.UTF_8));
            var products=(Map<?,?>)((Map<?,?>)data.get("products")).get(role().catalogKey);
            var lines=new StringJoiner("\n");
            products.forEach((id,values)->{
                var row=(List<?>)values;
                lines.add(id+" "+((Number)row.get(0)).intValue()+" "+((Number)row.get(1)).intValue()+" "+((Number)row.get(2)).intValue());
            });
            stock.setText(lines.toString());
        }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
    }
}
