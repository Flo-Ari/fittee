package com.fittee.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

final class Backup {
    static final int MAX_BYTES = 12 * 1024 * 1024;

    record Day(Double weight, Set<Training.Part> parts, boolean manualParts) {
        Day {
            if (weight != null && (!Double.isFinite(weight) || weight < 1 || weight > 700)) {
                throw new IllegalArgumentException("体重须为 1–700 kg");
            }
            parts = Set.copyOf(parts);
            if (!manualParts && !parts.isEmpty()) throw new IllegalArgumentException("自动部位不能写入日历");
        }

        Day(Double weight, Set<Training.Part> parts) {
            this(weight, parts, !parts.isEmpty());
        }
    }

    record Data(Map<LocalDate, Day> days, List<Training.Session> sessions, boolean mondayFirst,
                Set<String> favoriteFoods, Set<Training.Exercise> favoriteExercises) {
        Data {
            days = Map.copyOf(days);
            sessions = List.copyOf(sessions);
            favoriteFoods = Set.copyOf(favoriteFoods);
            favoriteExercises = Set.copyOf(favoriteExercises);
        }

        Data(Map<LocalDate, Day> days, List<Training.Session> sessions, boolean mondayFirst) {
            this(days, sessions, mondayFirst, Set.of(), Set.of());
        }

        static Data empty() {
            return new Data(Map.of(), List.of(), true);
        }

        Data withDay(LocalDate date, Day day) {
            Map<LocalDate, Day> updated = new TreeMap<>(days);
            if (day.weight() == null && !day.manualParts()) updated.remove(date);
            else updated.put(date, day);
            return new Data(updated, sessions, mondayFirst, favoriteFoods, favoriteExercises);
        }

        Map<LocalDate, Set<Training.Part>> partsByDate() {
            Map<LocalDate, Set<Training.Part>> result = new TreeMap<>();
            for (Training.Session session : sessions) {
                Day day = days.get(session.date());
                if (day != null && day.manualParts()) continue;
                Set<Training.Part> parts = result.computeIfAbsent(session.date(),
                        date -> EnumSet.noneOf(Training.Part.class));
                for (Training.ExerciseLog log : session.exercises()) parts.addAll(log.exercise().parts);
            }
            days.forEach((date, day) -> {
                if (day.manualParts()) result.put(date, day.parts());
            });
            return result;
        }

        Data withSession(Training.Session session) {
            List<Training.Session> updated = new ArrayList<>(sessions);
            for (int i = 0; i < updated.size(); i++) {
                if (updated.get(i).id().equals(session.id())) {
                    updated.set(i, session);
                    return new Data(days, updated, mondayFirst, favoriteFoods, favoriteExercises);
                }
            }
            updated.add(session);
            return new Data(days, updated, mondayFirst, favoriteFoods, favoriteExercises);
        }

        Data withoutSession(String id) {
            List<Training.Session> updated = new ArrayList<>(sessions);
            updated.removeIf(session -> session.id().equals(id));
            return new Data(days, updated, mondayFirst, favoriteFoods, favoriteExercises);
        }

        Data withWeekStart(boolean monday) {
            return new Data(days, sessions, monday, favoriteFoods, favoriteExercises);
        }

        Data toggleFood(String name) {
            return new Data(days, sessions, mondayFirst, toggled(favoriteFoods, name), favoriteExercises);
        }

        Data toggleExercise(Training.Exercise exercise) {
            return new Data(days, sessions, mondayFirst, favoriteFoods, toggled(favoriteExercises, exercise));
        }

        private static <T> Set<T> toggled(Set<T> original, T item) {
            Set<T> result = new HashSet<>(original);
            if (!result.remove(item)) result.add(item);
            return result;
        }
    }

    static byte[] encode(Data data) throws JSONException {
        JSONArray days = new JSONArray();
        for (var entry : new TreeMap<>(data.days()).entrySet()) {
            Day day = entry.getValue();
            JSONArray parts = new JSONArray();
            for (Training.Part part : Training.Part.values()) {
                if (day.parts().contains(part)) parts.put(part.name());
            }
            days.put(new JSONObject().put("date", entry.getKey().toString())
                    .put("weightKg", day.weight() == null ? JSONObject.NULL : day.weight())
                    .put("parts", parts).put("manualParts", day.manualParts()));
        }
        JSONArray sessions = new JSONArray();
        for (var session : data.sessions()) {
            JSONArray exercises = new JSONArray();
            for (var log : session.exercises()) {
                JSONArray sets = new JSONArray();
                for (var set : log.sets()) {
                    JSONObject row = new JSONObject();
                    if (set instanceof Training.WorkSet work) row.put("kg", work.kg()).put("reps", work.reps());
                    else if (set instanceof Training.TimedSet timed) row.put("seconds", timed.seconds());
                    else if (set instanceof Training.InclineSet incline) {
                        row.put("grade", incline.grade()).put("speed", incline.speed())
                                .put("seconds", incline.duration().seconds());
                    }
                    sets.put(row);
                }
                exercises.put(new JSONObject().put("exercise", log.exercise().name()).put("sets", sets));
            }
            JSONObject row = new JSONObject().put("id", session.id()).put("date", session.date().toString())
                    .put("savedAt", session.savedAt()).put("exercises", exercises);
            if (session.start() != null) row.put("start", session.start().toString()).put("end", session.end().toString());
            sessions.put(row);
        }
        JSONArray exercises = new JSONArray();
        for (Training.Exercise exercise : Training.Exercise.values()) {
            if (data.favoriteExercises().contains(exercise)) exercises.put(exercise.name());
        }
        return new JSONObject().put("format", "fittee-backup").put("version", 3)
                .put("days", days).put("sessions", sessions)
                .put("favorites", new JSONObject().put("foods", new JSONArray(new TreeSet<>(data.favoriteFoods())))
                        .put("exercises", exercises))
                .put("preferences", new JSONObject().put("mondayFirst", data.mondayFirst()))
                .toString().getBytes(StandardCharsets.UTF_8);
    }

    static Data decode(byte[] bytes) throws JSONException {
        if (bytes.length > MAX_BYTES) throw new JSONException("备份文件过大");
        try {
            JSONObject json = object(utf8(bytes));
            if (!"fittee-backup".equals(json.get("format"))) throw new JSONException("这不是 Fittee 备份");
            long version = integer(json, "version");
            if (version < 1 || version > 3) throw new JSONException("此版本无法恢复该备份格式");
            Map<LocalDate, Day> days = new TreeMap<>();
            JSONArray dayRows = json.getJSONArray("days");
            for (int i = 0; i < dayRows.length(); i++) {
                JSONObject row = dayRows.getJSONObject(i);
                LocalDate date = date(row);
                Object weight = row.get("weightKg");
                Set<Training.Part> parts = EnumSet.noneOf(Training.Part.class);
                JSONArray items = row.getJSONArray("parts");
                for (int j = 0; j < items.length(); j++) {
                    require(parts.add(Training.Part.valueOf(string(items.get(j)))));
                }
                Double kg = weight == JSONObject.NULL ? null : decimal(weight);
                Object manual = version >= 3 ? row.get("manualParts") : !parts.isEmpty();
                require(manual instanceof Boolean);
                require(days.put(date, new Day(kg, parts, (Boolean) manual)) == null);
            }
            List<Training.Session> sessions = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            JSONArray sessionRows = json.getJSONArray("sessions");
            for (int i = 0; i < sessionRows.length(); i++) {
                JSONObject row = sessionRows.getJSONObject(i);
                String id = string(row.get("id"));
                require(UUID.fromString(id).toString().equals(id) && ids.add(id));
                long savedAt = integer(row, "savedAt");
                require(savedAt > 0);
                JSONArray logs = row.getJSONArray("exercises");
                require(logs.length() > 0);
                Set<Training.Exercise> seen = EnumSet.noneOf(Training.Exercise.class);
                List<Training.ExerciseLog> exercises = new ArrayList<>();
                for (int j = 0; j < logs.length(); j++) {
                    JSONObject log = logs.getJSONObject(j);
                    Training.Exercise exercise = Training.Exercise.valueOf(string(log.get("exercise")));
                    require(seen.add(exercise));
                    JSONArray sets = log.getJSONArray("sets");
                    require(sets.length() > 0);
                    List<Training.SetRecord> recorded = new ArrayList<>();
                    for (int k = 0; k < sets.length(); k++) {
                        JSONObject set = sets.getJSONObject(k);
                        if (version == 1) require(exercise.kind == Training.Kind.WEIGHT
                                || exercise.kind == Training.Kind.BODYWEIGHT);
                        recorded.add(switch (exercise.kind) {
                            case WEIGHT, BODYWEIGHT -> new Training.WorkSet(decimal(set.get("kg")),
                                    Math.toIntExact(integer(set, "reps")));
                            case HOLD, ELLIPTICAL -> duration(set);
                            case INCLINE -> new Training.InclineSet(decimal(set.get("grade")),
                                    decimal(set.get("speed")), duration(set));
                        });
                    }
                    exercises.add(new Training.ExerciseLog(exercise, recorded));
                }
                LocalTime start = null;
                LocalTime end = null;
                if (version >= 2 && (row.has("start") || row.has("end"))) {
                    start = LocalTime.parse(string(row.get("start")));
                    end = LocalTime.parse(string(row.get("end")));
                }
                sessions.add(new Training.Session(id, date(row), savedAt, start, end, exercises));
            }
            Object preference = json.getJSONObject("preferences").get("mondayFirst");
            require(preference instanceof Boolean);
            Set<String> favoriteFoods = new HashSet<>();
            Set<Training.Exercise> favoriteExercises = EnumSet.noneOf(Training.Exercise.class);
            if (version >= 2) {
                JSONObject favorites = json.getJSONObject("favorites");
                JSONArray foods = favorites.getJSONArray("foods");
                for (int i = 0; i < foods.length(); i++) {
                    String name = string(foods.get(i));
                    require(!name.isBlank() && name.length() <= 200 && favoriteFoods.add(name));
                }
                JSONArray exercises = favorites.getJSONArray("exercises");
                for (int i = 0; i < exercises.length(); i++) {
                    Training.Exercise exercise = Training.Exercise.valueOf(string(exercises.get(i)));
                    require(!exercise.legacy && favoriteExercises.add(exercise));
                }
            }
            return new Data(days, sessions, (Boolean) preference, favoriteFoods, favoriteExercises);
        } catch (CharacterCodingException | RuntimeException e) {
            throw new JSONException("备份内容格式无效");
        }
    }

    private static Training.TimedSet duration(JSONObject row) throws JSONException {
        return new Training.TimedSet(Math.toIntExact(integer(row, "seconds")));
    }

    static JSONObject object(String text) throws JSONException {
        int depth = 0;
        boolean quoted = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (quoted) {
                if (character == '\\') index++;
                else if (character == '"') quoted = false;
            } else if (character == '"') quoted = true;
            else if (character == '{' || character == '[') {
                if (++depth > 48) throw new JSONException("JSON 嵌套过深");
            } else if (character == '}' || character == ']') depth--;
            else if (character == '\'') throw new JSONException("无效的 JSON 文本");
        }
        JSONTokener tokens = new JSONTokener(text);
        Object value = tokens.nextValue();
        if (!(value instanceof JSONObject) || tokens.nextClean() != 0) throw new JSONException("无效的 JSON 对象");
        return (JSONObject) value;
    }

    static String utf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    static long integer(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Integer) && !(value instanceof Long)) throw new JSONException("无效整数 " + key);
        return ((Number) value).longValue();
    }

    static String string(Object value) throws JSONException {
        if (!(value instanceof String)) throw new JSONException("无效文本");
        return (String) value;
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        if (input == null) throw new IOException("无法打开文件");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int count; (count = input.read(buffer)) != -1; ) {
            if (output.size() + count > limit) throw new IOException("文件超过大小上限");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static double decimal(Object value) {
        require(value instanceof Number);
        return ((Number) value).doubleValue();
    }

    private static LocalDate date(JSONObject row) throws JSONException {
        String value = string(row.get("date"));
        LocalDate date = LocalDate.parse(value);
        require(date.getYear() >= 1900 && date.getYear() <= 9999 && value.equals(date.toString()));
        return date;
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException();
    }

    private Backup() {}
}
