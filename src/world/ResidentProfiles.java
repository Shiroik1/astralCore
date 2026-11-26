package world;

import dialogue.DialogueGraph;
import main.MiniJson;

import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Authored daily routines and appearances. Dialogue uses the same graph format as authored NPCs. */
public final class ResidentProfiles {
    public enum Activity {
        IDLE, WALKING, WORKING, RESTING, SOCIALIZING, DINING, STROLLING,
        RETURNING_HOME, SLEEPING, TALKING_TO_PLAYER, FLEEING_DANGER
    }

    public record Appearance(String id, String gender, String age, Color skin, Color torso,
                             art.CharacterOutfit.Theme theme, int hairStyle, int hairColor, art.FaceArt face) {}
    public record Personality(String id, double innChance) {}
    public record Role(String id, String workplace, String schedule, String appearance) {}
    public record Shift(int minute, Activity activity) {}

    public static final ResidentProfiles DATA = new ResidentProfiles();
    private final Map<String, List<String>> names = new HashMap<>();
    private final Map<String, Appearance> appearances = new LinkedHashMap<>();
    private final Map<String, Personality> personalities = new LinkedHashMap<>();
    private final Map<String, Role> roles = new LinkedHashMap<>();
    private final Map<String, List<Shift>> schedules = new HashMap<>();
    private final DialogueGraph dialogue;

    private ResidentProfiles() {
        try (var file = ResidentProfiles.class.getResourceAsStream("/village/residents.json")) {
            if (file == null) throw new IOException("Missing village resident profiles");
            var root = (Map<?, ?>) MiniJson.parse(new String(file.readAllBytes(), StandardCharsets.UTF_8));
            ((Map<?, ?>) root.get("names")).forEach((gender, list) ->
                    names.put(gender.toString(), ((List<?>) list).stream().map(Object::toString).toList()));
            for (Object entry : (List<?>) root.get("appearances")) {
                var d = (Map<?, ?>) entry;
                var face = new art.FaceArt(number(d,"eyes"), number(d,"eyeColor"), number(d,"mustache"),
                        number(d,"mustacheColor"), number(d,"beard"), number(d,"beardColor"));
                if (!face.valid()) throw new IllegalArgumentException("Invalid face for " + d.get("id"));
                var a = new Appearance(value(d, "id"), value(d, "gender"), value(d, "age"),
                        color(d, "skin"), color(d, "torso"),
                        art.CharacterOutfit.Theme.valueOf(value(d, "theme")),
                        ((Number) d.get("hairStyle")).intValue(), ((Number)d.get("hairColor")).intValue(), face);
                if (!art.Hairstyles.valid(a.hairStyle()) || !art.Hairstyles.validColor(a.hairColor()))
                    throw new IllegalArgumentException("Unknown exported hairstyle or hair color " + a.id());
                appearances.put(a.id(), a);
            }
            ((Map<?, ?>) root.get("personalities")).forEach((key, val) -> {
                var p = (Map<?, ?>) val;
                personalities.put(key.toString(), new Personality(key.toString(), ((Number)p.get("innChance")).doubleValue()));
            });
            ((Map<?, ?>) root.get("schedules")).forEach((key, rows) -> {
                var shifts = new ArrayList<Shift>();
                for (Object row : (List<?>) rows) {
                    var pair = (List<?>) row;
                    shifts.add(new Shift(((Number) pair.getFirst()).intValue(), Activity.valueOf(pair.get(1).toString())));
                }
                shifts.sort(Comparator.comparingInt(Shift::minute));
                if (shifts.isEmpty() || shifts.getFirst().minute() != 0 || shifts.getLast().minute() >= 1440)
                    throw new IllegalArgumentException("Resident schedule must start at midnight");
                schedules.put(key.toString(), List.copyOf(shifts));
            });
            for (Object entry : (List<?>) root.get("roles")) {
                var d = (Map<?, ?>) entry;
                var role = new Role(value(d, "id"), value(d, "workplace"), value(d, "schedule"),
                        (String) d.get("appearance"));
                if (!schedules.containsKey(role.schedule()) || role.appearance() != null
                        && !appearances.containsKey(role.appearance()))
                    throw new IllegalArgumentException("Unknown schedule or appearance for " + role.id());
                roles.put(role.id(), role);
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Invalid resident profiles", e);
        }
        dialogue = DialogueGraph.load("/dialogue/village-residents.json").orElse(null);
    }

    private static String value(Map<?, ?> node, String key) { return node.get(key).toString(); }
    private static Color color(Map<?, ?> node, String key) { return Color.decode("#" + value(node, key)); }

    public List<String> names(String gender) { return names.getOrDefault(gender, List.of()); }
    public Collection<Appearance> appearances() { return Collections.unmodifiableCollection(appearances.values()); }
    public Collection<Personality> personalities() { return Collections.unmodifiableCollection(personalities.values()); }
    public Collection<Role> roles() { return Collections.unmodifiableCollection(roles.values()); }
    public Appearance appearance(String id) { return appearances.getOrDefault(id, appearances.values().iterator().next()); }
    public Personality personality(String id) { return personalities.getOrDefault(id, personalities.values().iterator().next()); }
    public Role role(String id) { return roles.getOrDefault(id, roles.get("villager")); }

    private static int number(Map<?,?> data, String key) {
        return data.containsKey(key) ? ((Number)data.get(key)).intValue() : 0;
    }

    public Shift shift(String role, int localMinute) {
        return shiftForSchedule(role(role).schedule(), localMinute);
    }

    public Shift shiftForSchedule(String id, int localMinute) {
        var schedule = schedules.getOrDefault(id, schedules.get(role("villager").schedule()));
        Shift selected = schedule.getFirst();
        for (var shift : schedule) {
            if (shift.minute() > localMinute) break;
            selected = shift;
        }
        return selected;
    }

    public Shift nextShift(String role, int localMinute) {
        var schedule = schedules.get(role(role).schedule());
        for (var shift : schedule) if (shift.minute() > localMinute) return shift;
        return schedule.getFirst();
    }

    public String text(String id, String name, String village) {
        var node = dialogue == null ? null : dialogue.node(id);
        return node == null || node.text() == null ? "" : node.text().replace("{name}", name).replace("{village}", village);
    }
}
