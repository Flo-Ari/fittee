package com.fittee.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.fittee.app.Training.Exercise.BENCH;
import static com.fittee.app.Training.Exercise.PULLUP;
import static org.junit.Assert.*;

public class DomainTest {
    @Test public void weightHighlightsCoverSinglesPairsAndTies() {
        assertEquals(new WeightHistory.Highlights(0, 0, 0), highlights(68.4));
        assertEquals(List.of(0), highlights(68.4).points());
        assertEquals(List.of(1, 0), highlights(64, 70.25).points());
        assertEquals(List.of(0, 1), highlights(70.25, 64).points());
        assertEquals(List.of(2), highlights(65, 65, 65).points());
        assertEquals(List.of(2, 1), highlights(71, 64, 71).points());
        assertEquals(List.of(0, 2), highlights(71, 64, 64).points());
        assertEquals(List.of(2, 3, 4), highlights(71, 64, 71, 64, 69).points());
    }

    private static WeightHistory.Highlights highlights(double... values) {
        var entries = new java.util.ArrayList<WeightHistory.Entry>();
        for (int i = 0; i < values.length; i++) {
            entries.add(new WeightHistory.Entry(DATE.plusDays(i), values[i]));
        }
        return WeightHistory.highlights(entries);
    }
    private static final LocalDate DATE = LocalDate.of(2026, 1, 12);

    @Test public void dailyWeightReplacesAndPartsStayIndependentOfTraining() {
        var state = Backup.Data.empty().withDay(DATE, new Backup.Day(70.1, Set.of(Training.Part.CHEST)))
                .withSession(session(DATE, 1, BENCH, new Training.WorkSet(50, 8)))
                .withDay(DATE, new Backup.Day(70.7, Set.of(Training.Part.BACK, Training.Part.ARMS)));
        assertEquals(1, state.days().size());
        assertEquals(70.7, state.days().get(DATE).weight(), 0);
        assertEquals(Set.of(Training.Part.BACK, Training.Part.ARMS), state.days().get(DATE).parts());
        assertEquals(1, state.sessions().get(0).setCount());
    }

    @Test public void versionTwoMigratesManualPartsAndKeepsAmbiguousSessionBoundaries() throws Exception {
        var oldDay = DATE.minusDays(1);
        var bench = session(DATE, 1, BENCH, set(45, 8));
        var pull = session(DATE, 2, PULLUP, set(0, 9));
        var existing = Backup.Data.empty().withSession(bench).withSession(pull)
                .withSession(session(oldDay, 3, BENCH, set(30, 8)))
                .withDay(DATE, new Backup.Day(70d, Set.of()))
                .withDay(oldDay, new Backup.Day(null, Set.of(Training.Part.ARMS)));
        var legacy = Backup.object(Backup.utf8(Backup.encode(existing))).put("version", 2);
        for (int i = 0; i < legacy.getJSONArray("days").length(); i++) {
            legacy.getJSONArray("days").getJSONObject(i).remove("manualParts");
        }
        var migrated = Backup.decode(bytes(legacy.toString()));
        assertEquals(existing.sessions(), migrated.sessions());
        assertFalse(migrated.days().get(DATE).manualParts());
        assertTrue(migrated.days().get(oldDay).manualParts());
        assertEquals(Set.of(Training.Part.CHEST, Training.Part.BACK), migrated.partsByDate().get(DATE));
        assertEquals(Set.of(Training.Part.ARMS), migrated.partsByDate().get(oldDay));
    }

    @Test public void explicitEmptyOverrideSurvivesRestoreThenAllowsAutomaticUpdates() throws Exception {
        var bench = session(DATE, 1, BENCH, set(45, 8));
        var moved = new Training.Session(bench.id(), DATE.plusDays(1), bench.savedAt(),
                LocalTime.of(23, 50), LocalTime.of(0, 20), bench.exercises());
        var covered = Backup.Data.empty().withSession(bench).withDay(DATE, new Backup.Day(null, Set.of(), true));
        var restored = Backup.decode(Backup.encode(covered));
        assertEquals(covered, restored);
        assertTrue(restored.days().get(DATE).manualParts());
        assertEquals(Set.of(), restored.partsByDate().get(DATE));
        var automatic = restored.withDay(DATE, new Backup.Day(null, Set.of(), false));
        assertFalse(automatic.days().containsKey(DATE));
        assertEquals(Set.of(Training.Part.CHEST), automatic.partsByDate().get(DATE));
        var edited = automatic.withSession(moved);
        assertFalse(edited.partsByDate().containsKey(DATE));
        assertTrue(edited.sessions().get(0).overnight());
        assertEquals(Set.of(Training.Part.CHEST), edited.partsByDate().get(DATE.plusDays(1)));
        assertTrue(edited.withoutSession(bench.id()).partsByDate().isEmpty());
    }

    @Test public void weightMonthsUseChronologicalEndpointsAndOmitMissingMonths() {
        var dec1 = LocalDate.of(2025, 12, 1);
        var dec20 = LocalDate.of(2025, 12, 20);
        var feb5 = LocalDate.of(2026, 2, 5);
        var state = Backup.Data.empty()
                .withDay(feb5, new Backup.Day(80d, Set.of()))
                .withDay(dec20, new Backup.Day(77d, Set.of()))
                .withDay(dec1, new Backup.Day(70d, Set.of()))
                .withDay(dec1.plusDays(1), new Backup.Day(90d, Set.of()));
        var entries = WeightHistory.entries(state);
        assertEquals(dec1, entries.get(0).date());
        var months = WeightHistory.months(entries);
        assertEquals(List.of(java.time.YearMonth.of(2025, 12), java.time.YearMonth.of(2026, 2)),
                months.stream().map(WeightHistory.Month::month).toList());
        assertEquals(10, months.get(0).percent(), 0.001);
        assertNull(months.get(1).percent());
        assertEquals(80, WeightHistory.latest(state).kg(), 0.001);
        var revised = state.withDay(dec20, new Backup.Day(63d, Set.of()));
        assertEquals(-10, WeightHistory.months(WeightHistory.entries(revised)).get(0).percent(), 0.001);
    }

    @Test public void energyEstimatesUseKilogramsCentimetersMinutesAndValidatedBounds() {
        assertEquals(1648.75, EnergyEstimate.resting(70, 175, 30, EnergyEstimate.Profile.MALE), 0.001);
        assertEquals(1482.75, EnergyEstimate.resting(70, 175, 30, EnergyEstimate.Profile.FEMALE), 0.001);
        var moderate = EnergyEstimate.Activity.ELLIPTICAL.intensities.get(0);
        assertEquals("02048", moderate.code());
        assertEquals(175, EnergyEstimate.activity(70, 30, moderate), 0.001);
        assertEquals(315, EnergyEstimate.activity(70, 30, EnergyEstimate.Activity.ELLIPTICAL.intensities.get(1)), 0.001);
        assertEquals(122.5, EnergyEstimate.activity(70, 30, EnergyEstimate.Activity.STRENGTH.intensities.get(0)), 0.001);
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.activity(70, 0, moderate));
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.activity(70, 1440.1, moderate));
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.activity(Double.NaN, 30, moderate));
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.resting(70, 175, 18, EnergyEstimate.Profile.MALE));
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.resting(70, 301, 30, EnergyEstimate.Profile.FEMALE));
        assertThrows(IllegalArgumentException.class, () -> EnergyEstimate.resting(1, 50, 78, EnergyEstimate.Profile.FEMALE));
    }

    @Test public void loadedTrendUsesHeaviestSetAndHigherRepsForTies() {
        var old = session(DATE.minusDays(1), 3, BENCH, set(20, 40), set(60, 8), set(60, 9));
        var sameDay = session(DATE, 5, BENCH, set(60, 3), set(65, 3));
        var future = session(DATE.plusDays(1), 1, BENCH, set(90, 1));
        var history = Training.history(List.of(future, sameDay, old), BENCH);
        assertEquals(List.of(set(60, 9), set(65, 3), set(90, 1)), history.stream().map(Training.History::heaviest).toList());
        assertEquals(sameDay, Training.previous(List.of(future, sameDay, old), BENCH, DATE, null).session());
        assertEquals(old, Training.previous(List.of(future, sameDay, old), BENCH, DATE, sameDay.id()).session());
        assertNull(Training.previous(List.of(old), PULLUP, DATE, null));
    }

    @Test public void bodyweightTrendKeepsIndependentSeries() {
        var bodyweight = session(DATE, 1, PULLUP, set(0, 9), set(0, 14), set(10, 4), set(12, 3), set(12, 5));
        var weighted = session(DATE.plusDays(2), 2, PULLUP, set(16, 1));
        var onlyBodyweight = session(DATE.plusDays(3), 3, PULLUP, set(0, 20));
        var history = Training.history(List.of(onlyBodyweight, bodyweight, weighted), PULLUP);
        assertEquals(set(0, 14), history.get(0).unweighted());
        assertEquals(set(12, 5), history.get(0).heaviest());
        assertNull(history.get(1).unweighted());
        assertNull(history.get(2).heaviest());
        assertEquals(set(0, 20), history.get(2).unweighted());
    }

    @Test public void backupRoundTripAndValidation() throws Exception {
        Backup.Data data = new Backup.Data(Map.of(DATE, new Backup.Day(71.15, Set.of(Training.Part.CORE)),
                DATE.plusDays(1), new Backup.Day(null, Set.of(Training.Part.ARMS))),
                List.of(session(DATE, 7, PULLUP, set(0, 10), set(4.5, 7))), false);
        byte[] backup = Backup.encode(data);
        assertEquals(data, Backup.decode(backup));
        JSONObject original = Backup.object(Backup.utf8(backup));
        var wrongVersion = new JSONObject(original.toString()).put("version", 4);
        assertThrows(JSONException.class, () -> Backup.decode(bytes(wrongVersion.toString())));
        var duplicateDay = new JSONObject(original.toString());
        duplicateDay.getJSONArray("days").put(duplicateDay.getJSONArray("days").get(0));
        assertThrows(JSONException.class, () -> Backup.decode(bytes(duplicateDay.toString())));
        var duplicateSession = new JSONObject(original.toString());
        duplicateSession.getJSONArray("sessions").put(duplicateSession.getJSONArray("sessions").get(0));
        assertThrows(JSONException.class, () -> Backup.decode(bytes(duplicateSession.toString())));
        var badSet = new JSONObject(original.toString());
        badSet.getJSONArray("sessions").getJSONObject(0).getJSONArray("exercises").getJSONObject(0)
                .getJSONArray("sets").getJSONObject(0).put("reps", "10");
        assertThrows(JSONException.class, () -> Backup.decode(bytes(badSet.toString())));
        assertThrows(JSONException.class, () -> Backup.decode(bytes(original + " trailing")));
        assertThrows(JSONException.class, () -> Backup.decode(new byte[]{(byte) 0xFF}));
        assertThrows(IOException.class, () -> Backup.read(new ByteArrayInputStream(backup), 1));
    }

    @Test public void versionOneRetainsOldExerciseAndArmIds() throws Exception {
        Backup.Data original = Backup.Data.empty().withDay(DATE, new Backup.Day(69.3, Set.of(Training.Part.ARMS)))
                .withSession(session(DATE, 1, Training.Exercise.LAT_PULLDOWN, set(42, 8)))
                .withSession(session(DATE, 2, PULLUP, set(0, 12)))
                .withSession(session(DATE, 3, Training.Exercise.SHOULDER_PRESS, set(25, 7)))
                .withSession(session(DATE, 4, BENCH, set(32, 6)));
        JSONObject old = Backup.object(Backup.utf8(Backup.encode(original)));
        old.put("version", 1);
        old.remove("favorites");
        Backup.Data migrated = Backup.decode(bytes(old.toString()));
        assertEquals(original, migrated);
        assertEquals(migrated, Backup.decode(Backup.encode(migrated)));
        assertTrue(Training.history(migrated.sessions(), Training.Exercise.LAT_OVERHAND).isEmpty());
        assertEquals(set(42, 8), Training.history(migrated.sessions(), Training.Exercise.LAT_PULLDOWN).get(0).heaviest());
        assertEquals(Set.of(Training.Part.ARMS), migrated.days().get(DATE).parts());
        assertNull(migrated.sessions().get(0).start());
    }

    @Test public void timedRecordsAndFavoritesSurviveRestoreAndUnrelatedEdits() throws Exception {
        var duration = new Training.TimedSet(125);
        var cardio = new Training.Session(UUID.randomUUID().toString(), DATE, 7,
                LocalTime.of(23, 50), LocalTime.of(0, 20), List.of(
                new Training.ExerciseLog(Training.Exercise.HANG, List.of(duration)),
                new Training.ExerciseLog(Training.Exercise.ELLIPTICAL, List.of(new Training.TimedSet(780))),
                new Training.ExerciseLog(Training.Exercise.INCLINE_WALK, List.of(
                        new Training.InclineSet(10, 4, duration), new Training.InclineSet(12, 4, duration)))));
        var original = Backup.Data.empty().toggleFood("米饭（熟）").toggleExercise(Training.Exercise.HANG)
                .withWeekStart(false).withSession(cardio).withSession(cardio)
                .withDay(DATE, new Backup.Day(70d, Set.of(Training.Part.BICEPS)));
        var restored = Backup.decode(Backup.encode(original));
        assertEquals(original, restored);
        assertEquals(1, restored.sessions().size());
        assertTrue(restored.sessions().get(0).overnight());
        assertEquals(Set.of("米饭（熟）"), restored.favoriteFoods());
        assertEquals(Set.of(Training.Exercise.HANG), restored.favoriteExercises());
        assertEquals(restored.favoriteFoods(), restored.withoutSession(cardio.id()).favoriteFoods());
        assertThrows(IllegalArgumentException.class, () -> new Training.ExerciseLog(Training.Exercise.HANG, List.of(set(1, 1))));
    }

    @Test public void inclineTrendUsesIndependentGradeAndSpeedAndLongestSetInEachSession() {
        var incline = Training.Exercise.INCLINE_WALK;
        var first = new Training.Session(UUID.randomUUID().toString(), DATE, 1, List.of(
                new Training.ExerciseLog(incline, List.of(
                        slope(10, 3.5, 120), slope(10, 3.5, 300), slope(10, 4, 240)))));
        var second = new Training.Session(UUID.randomUUID().toString(), DATE.plusDays(1), 2, List.of(
                new Training.ExerciseLog(incline, List.of(slope(10, 3.5, 180), slope(12, 3.5, 600)))));
        TrendView.Chart chart = TrendView.charts(incline, Training.history(List.of(second, first), incline), false).get(0);
        assertEquals("爬坡时间（分钟）", chart.label());
        assertEquals(List.of(DATE, DATE.plusDays(1)), chart.dates());
        assertEquals(3, chart.series().size());
        assertEquals(List.of(new TrendView.Point(0, 5), new TrendView.Point(1, 3)), chart.series().get(0).points());
        assertEquals(List.of(new TrendView.Point(0, 4)), chart.series().get(1).points());
        assertEquals(List.of(new TrendView.Point(1, 10)), chart.series().get(2).points());
    }

    private static Training.InclineSet slope(double grade, double speed, int seconds) {
        return new Training.InclineSet(grade, speed, new Training.TimedSet(seconds));
    }

    @Test public void restoreKeepsOldDataOnWriteFailureAndSnapshotsCanBeRestored() throws Exception {
        Path directory = Files.createTempDirectory("fittee-restore");
        try {
            var local = new LocalStore(directory.toFile());
            Backup.Data data = Backup.Data.empty().withDay(DATE, new Backup.Day(71.0, Set.of()));
            local.save(data);
            Path blocker = Files.createDirectory(directory.resolve("fittee.json.pending"));
            assertThrows(IOException.class, () -> local.restore(Backup.Data.empty()));
            assertEquals(data, local.data());
            assertEquals(data, new LocalStore(directory.toFile()).data());
            assertEquals(data, LocalStore.readSnapshot(local.snapshots().get(0)));
            Files.delete(blocker);
            local.restore(Backup.Data.empty());
            assertEquals(Backup.Data.empty(), new LocalStore(directory.toFile()).data());
            var snapshot = local.snapshots().get(0);
            local.restore(LocalStore.readSnapshot(snapshot));
            assertEquals(data, new LocalStore(directory.toFile()).data());
        } finally {
            try (var files = Files.walk(directory)) {
                for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    @Test public void catalogCanSearchAliasesAndCalculateGramsOrPortions() throws Exception {
        FoodCatalog catalog = new FoodCatalog(Files.newInputStream(Path.of("src/main/assets/foods.tsv")));
        FoodCatalog.Food rice = catalog.exact("白米饭");
        assertNotNull(rice);
        assertEquals("米饭（熟）", catalog.search("米饭", null).get(0).name());
        assertEquals(130, rice.calories(100), .0001);
        assertEquals(195, rice.calories(rice.grams()), .0001);
        assertEquals(390, rice.calories(rice.grams() * 2), .0001);
        assertEquals(104.65, rice.calories(80.5), .0001);
        assertTrue(catalog.search("白米饭", "零食").isEmpty());
        assertNull(catalog.exact("鱼香茄子"));
        assertThrows(IllegalArgumentException.class, () -> rice.calories(-1));
    }

    @Test public void visionRequestAndResponseAreLimitedToCandidateNames() throws Exception {
        var body = Vision.request("test-vision", "data:image/jpeg;base64,AA");
        var content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content");
        assertEquals("image_url", content.getJSONObject(1).getString("type"));
        assertEquals("data:image/jpeg;base64,AA", content.getJSONObject(1).getJSONObject("image_url").getString("url"));
        var response = new JSONObject().put("choices", new JSONArray().put(new JSONObject().put("message",
                new JSONObject().put("content", "```json\n{\"foods\":[\"鸡蛋\",\"鱼香茄子\",\"鸡蛋\"],\"kcal\":1000}\n```"))));
        assertEquals(List.of("鸡蛋", "鱼香茄子"), Vision.candidates(response));
        assertEquals("https://example.com/v1/chat/completions", Vision.endpoint("https://example.com").toString());
        assertEquals("https://example.com/custom/chat/completions",
                Vision.endpoint("https://example.com/custom/chat/completions/").toString());
        assertThrows(IllegalArgumentException.class, () -> Vision.endpoint("http://example.com/v1"));
        assertThrows(IllegalArgumentException.class, () -> Vision.endpoint("https://user@example.com/v1"));
    }

    @Test public void rejectsUnboundOrInvalidUpdateMetadata() throws Exception {
        JSONObject manifest = new JSONObject().put("schemaVersion", 1).put("tag", "v0.1.1").put("version", "0.1.1")
                .put("applicationId", "com.fittee.app").put("asset", "fittee.apk").put("versionCode", 2)
                .put("size", 1000).put("sha256", "abcdef0123456789".repeat(4));
        assertEquals(2, Updates.parse(manifest, "v0.1.1", "com.fittee.app").versionCode());
        assertThrows(JSONException.class, () -> Updates.parse(manifest, "v0.1.2", "com.fittee.app"));
        assertThrows(JSONException.class, () -> Updates.parse(manifest, "v0.1.1", "com.example.other"));
        assertThrows(JSONException.class, () -> Updates.parse(new JSONObject(manifest.toString())
                .put("asset", "../fittee.apk"), "v0.1.1", "com.fittee.app"));
        assertThrows(JSONException.class, () -> Updates.parse(new JSONObject(manifest.toString())
                .put("size", 210L * 1024 * 1024), "v0.1.1", "com.fittee.app"));
        assertThrows(JSONException.class, () -> Updates.parse(new JSONObject(manifest.toString())
                .put("sha256", "garbage"), "v0.1.1", "com.fittee.app"));
    }

    @Test public void repeatedHistoricalSetsPreserveCountTrendAndBackupRoundTrip() throws Exception {
        var repeated = new Training.Session(UUID.randomUUID().toString(), DATE, 1,
                LocalTime.of(18, 0), LocalTime.of(18, 45), List.of(
                new Training.ExerciseLog(BENCH, List.of(set(55, 6), set(55, 6), set(60, 5))),
                new Training.ExerciseLog(PULLUP, List.of(set(0, 10), set(0, 10))),
                new Training.ExerciseLog(Training.Exercise.PLANK, List.of(
                        new Training.TimedSet(90), new Training.TimedSet(90))),
                new Training.ExerciseLog(Training.Exercise.INCLINE_WALK, List.of(
                        slope(8, 4.5, 300), slope(8, 4.5, 300)))));
        var original = Backup.Data.empty().withSession(repeated);
        var decoded = Backup.decode(Backup.encode(original));
        assertEquals(original, decoded);
        var restoredSession = decoded.sessions().get(0);
        assertEquals(9, restoredSession.setCount());
        assertEquals(3, restoredSession.exercises().get(0).sets().size());
        assertEquals(set(60, 5), Training.history(decoded.sessions(), BENCH).get(0).heaviest());
        assertEquals(restoredSession, Training.previous(decoded.sessions(), BENCH, DATE, null).session());
        var pullHistory = Training.history(decoded.sessions(), PULLUP);
        assertEquals(set(0, 10), pullHistory.get(0).unweighted());
        assertEquals(List.of(new TrendView.Point(0, 5)),
                TrendView.charts(Training.Exercise.INCLINE_WALK,
                        Training.history(decoded.sessions(), Training.Exercise.INCLINE_WALK), false)
                        .get(0).series().get(0).points());
    }

    private static Training.Session session(LocalDate date, long time, Training.Exercise exercise, Training.WorkSet... sets) {
        return new Training.Session(UUID.randomUUID().toString(), date, time,
                List.of(new Training.ExerciseLog(exercise, List.<Training.SetRecord>of(sets))));
    }

    private static Training.WorkSet set(double kg, int reps) {
        return new Training.WorkSet(kg, reps);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
