package com.fittee.app;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

final class TrainingPage {
    private static final int INTEGER = InputType.TYPE_CLASS_NUMBER;
    private static final int NUMBER = INTEGER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    private static final int MAX_SETS = 200;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final MainActivity app;
    private final Ui ui;
    private LocalDate selectedDate;
    private LocalTime selectedStart;
    private LocalTime selectedEnd;
    private String sessionId;
    private boolean analysis;
    private String filter = "";
    private Bundle oldState;

    TrainingPage(MainActivity app, Ui ui, Bundle state) {
        this.app = app;
        this.ui = ui;
        if (state == null) return;
        selectedDate = state.containsKey("trainingDate") ? LocalDate.parse(state.getString("trainingDate")) : null;
        selectedStart = state.containsKey("trainingStart") ? LocalTime.parse(state.getString("trainingStart")) : null;
        selectedEnd = state.containsKey("trainingEnd") ? LocalTime.parse(state.getString("trainingEnd")) : null;
        sessionId = state.getString("trainingSession");
        if (sessionId != null && currentSession() == null) resetSession();
        analysis = state.getBoolean("trainingAnalysis");
        filter = state.getString("exerciseFilter", "");
        if (state.containsKey("draftDate")) oldState = state;
    }

    void migrateOldState() {
        if (oldState == null) return;
        String[] names = oldState.getStringArray("draftExercises");
        String day = oldState.getString("draftDate");
        List<Training.ExerciseLog> logs = new ArrayList<>();
        StringBuilder identity = new StringBuilder("legacy-training:").append(day);
        if (names != null) for (String name : names) {
            double[] weights = oldState.getDoubleArray("draftKg-" + name);
            int[] reps = oldState.getIntArray("draftReps-" + name);
            if (weights == null || reps == null || weights.length != reps.length || reps.length == 0) continue;
            List<Training.SetRecord> sets = new ArrayList<>();
            for (int i = 0; i < reps.length; i++) sets.add(new Training.WorkSet(weights[i], reps[i]));
            logs.add(new Training.ExerciseLog(Training.Exercise.valueOf(name), sets));
            identity.append('/').append(name).append(sets);
        }
        if (!logs.isEmpty()) {
            String id = UUID.nameUUIDFromBytes(identity.toString().getBytes(StandardCharsets.UTF_8)).toString();
            var current = app.store.data();
            if (current.sessions().stream().noneMatch(item -> item.id().equals(id))
                    && !app.save(current.withSession(new Training.Session(id, LocalDate.parse(day),
                    System.currentTimeMillis(), logs)))) return;
            app.toast("已保留旧训练中录入的正式组");
        }
        oldState = null;
    }

    void saveState(Bundle state) {
        if (oldState != null) {
            state.putString("draftDate", oldState.getString("draftDate"));
            String[] names = oldState.getStringArray("draftExercises");
            state.putStringArray("draftExercises", names);
            if (names != null) for (String name : names) {
                state.putDoubleArray("draftKg-" + name, oldState.getDoubleArray("draftKg-" + name));
                state.putIntArray("draftReps-" + name, oldState.getIntArray("draftReps-" + name));
            }
        }
        state.putString("trainingSession", sessionId);
        if (selectedDate != null) state.putString("trainingDate", selectedDate.toString());
        if (selectedStart != null) state.putString("trainingStart", selectedStart.toString());
        if (selectedEnd != null) state.putString("trainingEnd", selectedEnd.toString());
        state.putBoolean("trainingAnalysis", analysis);
        state.putString("exerciseFilter", filter);
    }

    void resume(String page) {
        String prefix = "exercise/";
        if (page != null && page.startsWith(prefix)) history(Training.Exercise.valueOf(page.substring(prefix.length())));
    }

    private Training.Session currentSession() {
        return findSession(sessionId);
    }

    private Training.Session findSession(String id) {
        if (id == null) return null;
        for (Training.Session session : app.store.data().sessions()) {
            if (session.id().equals(id)) return session;
        }
        return null;
    }

    void library() {
        app.screen(analysis ? "analysis" : "library", "健身", null, null, body -> {
            LinearLayout tabs = ui.row();
            tabs.addView(ui.chip("训练", !analysis, () -> selectMode(false)), new LinearLayout.LayoutParams(0, -2, 1));
            ui.gap(tabs, 6);
            tabs.addView(ui.chip("分析", analysis, () -> selectMode(true)), new LinearLayout.LayoutParams(0, -2, 1));
            ui.gap(tabs, 6);
            tabs.addView(timingButton(() -> editTime(currentSession(), null)));
            body.addView(tabs);
            ui.gap(body, 10);
            if (analysis) analysis(body);
            else {
                filters(body);
                cards(body);
            }
        });
    }

    private void selectMode(boolean next) {
        if (analysis == next) return;
        analysis = next;
        library();
    }

    private View timingButton(Runnable open) {
        LinearLayout hit = ui.row();
        hit.setLayoutParams(new LinearLayout.LayoutParams(-2, ui.dp(44)));
        hit.setGravity(Gravity.CENTER);
        ui.pad(hit, 9, 0);
        ImageView clock = new ImageView(app);
        clock.setImageResource(R.drawable.fitness_clock);
        clock.setColorFilter(ui.ink);
        clock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hit.addView(clock, new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)));
        ui.gap(hit, 4);
        hit.addView(ui.text(app.getString(R.string.training_timing_action), 14, ui.ink, true));
        hit.setContentDescription(app.getString(R.string.training_timing));
        ui.click(hit, ui.sage, 12, 0, open);
        return hit;
    }

    void resetSession() {
        selectedDate = null;
        selectedStart = null;
        selectedEnd = null;
        sessionId = null;
    }

    private record Timing(LocalDate date, LocalTime start, LocalTime end) {}

    private Timing timing(Training.Session session) {
        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        LocalTime current = now.toLocalTime();
        if (session != null) {
            return new Timing(session.date(), session.start() == null ? current : session.start(),
                    session.end() == null ? current : session.end());
        }
        return new Timing(selectedDate == null ? now.toLocalDate() : selectedDate,
                selectedStart == null ? current : selectedStart, selectedEnd == null ? current : selectedEnd);
    }

    private void editTime(Training.Session session, Runnable historyBack) {
        Timing[] choice = {timing(session)};
        LinearLayout form = ui.column();
        ui.pad(form, 20, 8);
        TextView date = ui.chip("", false, () -> {});
        form.addView(date);
        ui.gap(form, 8);
        LinearLayout times = ui.row();
        TextView start = ui.button("", ui.forest, Color.WHITE, () -> {});
        TextView end = ui.button("", ui.sage, ui.ink, () -> {});
        ui.pad(start, 4, 8);
        ui.pad(end, 4, 8);
        times.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(times, 8);
        times.addView(end, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(times);
        Runnable refresh = () -> {
            date.setText(choice[0].date().toString());
            date.setContentDescription("训练日期 " + choice[0].date());
            start.setText(app.getString(R.string.training_start_time, TIME.format(choice[0].start())));
            end.setText(endText(choice[0].start(), choice[0].end()));
        };
        date.setOnClickListener(view -> pickDate(choice[0].date(), value -> {
            choice[0] = new Timing(value, choice[0].start(), choice[0].end());
            refresh.run();
        }));
        start.setOnClickListener(view -> pickTime(choice[0].start(), value -> {
            choice[0] = new Timing(choice[0].date(), value, choice[0].end());
            refresh.run();
        }));
        end.setOnClickListener(view -> pickTime(choice[0].end(), value -> {
            choice[0] = new Timing(choice[0].date(), choice[0].start(), value);
            refresh.run();
        }));
        refresh.run();
        if (session != null) {
            ui.gap(form, 6);
            ui.note(form, session.exercises().size() + " 个动作 · " + session.setCount() + " 个正式组");
        }
        var builder = new AlertDialog.Builder(app).setTitle(R.string.training_timing).setView(form)
                .setNegativeButton("取消", null).setPositiveButton(R.string.training_timing_save, null);
        if (session != null && historyBack == null) {
            builder.setNeutralButton("新一次训练", (dialog, which) -> {
                resetSession();
                editTime(null, null);
            });
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Timing selected = choice[0];
            if (session == null) {
                selectedDate = selected.date();
                selectedStart = selected.start();
                selectedEnd = selected.end();
            } else {
                var updated = new Training.Session(session.id(), selected.date(), session.savedAt(),
                        selected.start(), selected.end(), session.exercises());
                if (!app.save(app.store.data().withSession(updated))) return;
                if (historyBack != null) session(updated, historyBack);
            }
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void pickDate(LocalDate current, Consumer<LocalDate> apply) {
        DatePickerDialog dialog = new DatePickerDialog(app, (picker, year, month, day) ->
                apply.accept(LocalDate.of(year, month + 1, day)),
                current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth());
        ZoneId zone = ZoneId.systemDefault();
        dialog.getDatePicker().setMinDate(LocalDate.of(1900, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli());
        dialog.getDatePicker().setMaxDate(LocalDate.of(9999, 12, 31).atStartOfDay(zone).toInstant().toEpochMilli());
        dialog.show();
    }

    private void pickTime(LocalTime time, Consumer<LocalTime> apply) {
        new TimePickerDialog(app, (picker, hour, minute) -> apply.accept(LocalTime.of(hour, minute)),
                time.getHour(), time.getMinute(), true).show();
    }

    private void filters(LinearLayout body) {
        HorizontalScrollView scroll = new HorizontalScrollView(app);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = ui.row();
        filterChip(scroll, row, "", "全部");
        filterChip(scroll, row, "favorite", "收藏");
        for (Training.Part part : Training.Part.values()) {
            if (part != Training.Part.ARMS) filterChip(scroll, row, part.name(), part.label);
        }
        scroll.addView(row);
        body.addView(scroll);
        ui.gap(body, 8);
    }

    private void filterChip(HorizontalScrollView scroll, LinearLayout row, String key, String label) {
        if (row.getChildCount() > 0) ui.gap(row, 6);
        TextView chip = ui.chip(label, key.equals(filter), () -> { filter = key; library(); });
        row.addView(chip);
        if (!key.isEmpty() && key.equals(filter)) scroll.post(() -> scroll.scrollTo(
                Math.max(0, chip.getRight() - scroll.getWidth()), 0));
    }

    private void cards(LinearLayout body) {
        var favorites = app.store.data().favoriteExercises();
        List<Training.Exercise> visible = new ArrayList<>();
        for (Training.Exercise exercise : Training.Exercise.values()) {
            if (exercise.legacy) continue;
            if (filter.isEmpty() || (filter.equals("favorite") ? favorites.contains(exercise)
                    : exercise.parts.contains(Training.Part.valueOf(filter)))) visible.add(exercise);
        }
        if (visible.isEmpty()) ui.note(body, "还没有收藏的动作");
        for (int i = 0; i < visible.size(); i += 2) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            for (int j = i; j < Math.min(i + 2, visible.size()); j++) {
                Training.Exercise exercise = visible.get(j);
                if (j > i) ui.gap(row, 8);
                LinearLayout card = ui.card();
                ui.pad(card, 11, 10);
                ExerciseArt art = new ExerciseArt(app, exercise, ui);
                art.setBackground(ui.shape(ui.sage, 11, 0));
                card.addView(art, new LinearLayout.LayoutParams(-1, ui.dp(79)));
                ui.gap(card, 4);
                LinearLayout title = ui.row();
                title.addView(ui.text(exercise.label, 15, ui.ink, true), new LinearLayout.LayoutParams(0, -2, 1));
                if (favorites.contains(exercise)) {
                    ui.gap(title, 4);
                    TextView star = ui.text("★", 16, ui.accent, true);
                    star.setContentDescription("已收藏");
                    title.addView(star);
                }
                card.addView(title);
                ui.note(card, exercise.partLabels);
                ui.click(card, ui.surface, 16, ui.line, () -> record(exercise, currentSession(), null));
                row.addView(card, new LinearLayout.LayoutParams(0, -2, 1));
            }
            if (row.getChildCount() == 1) {
                ui.gap(row, 8);
                row.addView(new View(app), new LinearLayout.LayoutParams(0, 1, 1));
            }
            body.addView(row);
            ui.gap(body, 8);
        }
    }

    private void record(Training.Exercise exercise, Training.Session session, Runnable historyBack) {
        Timing time = session == null ? timing(null) : new Timing(session.date(), session.start(), session.end());
        String id = session == null ? UUID.randomUUID().toString() : session.id();
        List<Training.ExerciseLog> logs = session == null ? List.of() : session.exercises();
        List<Training.SetRecord> existing = List.of();
        int logIndex = -1;
        for (int i = 0; i < logs.size(); i++) {
            if (logs.get(i).exercise() == exercise) {
                logIndex = i;
                existing = logs.get(i).sets();
                break;
            }
        }
        int index = logIndex;

        TextView title = ui.text(exercise.label, 21, ui.ink, true);
        ui.pad(title, 18, 12);
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        ScrollView scroll = new ScrollView(app);
        LinearLayout form = ui.column();
        ui.pad(form, 18, 6);
        scroll.addView(form);
        var previous = Training.previous(app.store.data().sessions(), exercise, time.date(), id);
        if (previous != null) {
            ui.note(form, "上次 " + previous.session().date() + " · " + previous.log().sets().size()
                    + " 组 · " + describe(exercise, previous.heaviest() != null ? previous.heaviest()
                    : previous.unweighted() != null ? previous.unweighted() : previous.log().sets().get(0)));
        }
        ui.gap(form, 8);
        LinearLayout groups = ui.column();
        form.addView(groups);
        List<GroupFields> inputs = new ArrayList<>();
        if (existing.isEmpty()) addGroup(groups, inputs, exercise, null, 1);
        else {
            int first = 0;
            while (first < existing.size()) {
                Training.SetRecord set = existing.get(first);
                int next = first + 1;
                while (next < existing.size() && set.equals(existing.get(next))) next++;
                addGroup(groups, inputs, exercise, set, next - first);
                first = next;
            }
        }
        form.addView(ui.button("添加不同正式组", false, () -> {
            if (inputs.size() < MAX_SETS) addGroup(groups, inputs, exercise, null, 1);
        }));
        var builder = new AlertDialog.Builder(app).setCustomTitle(title).setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存记录", null);
        if (!exercise.legacy) builder.setNeutralButton("☆", null);
        AlertDialog dialog = builder.create();
        dialog.setOnDismissListener(ignored -> {
            if (historyBack == null) library();
            else session(findSession(id), historyBack);
        });
        dialog.setOnShowListener(ignored -> {
            TextView star = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (!exercise.legacy) {
                updateFavorite(star, exercise);
                star.setOnClickListener(view -> {
                    if (app.save(app.store.data().toggleExercise(exercise))) updateFavorite(star, exercise);
                });
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                List<Training.SetRecord> sets = new ArrayList<>();
                for (GroupFields fields : inputs) {
                    try {
                        int count = fields.quantity();
                        if (sets.size() + count > MAX_SETS) {
                            fields.count.setError("每个动作最多 200 组");
                            return;
                        }
                        Training.SetRecord set = fields.read(exercise.kind);
                        for (int i = 0; i < count; i++) sets.add(set);
                    } catch (IllegalArgumentException invalid) {
                        return;
                    }
                }
                if (sets.isEmpty()) {
                    app.toast("请至少记录一组");
                    return;
                }
                Training.ExerciseLog log = new Training.ExerciseLog(exercise, sets);
                List<Training.ExerciseLog> updatedLogs = new ArrayList<>(logs);
                if (index < 0) updatedLogs.add(log);
                else updatedLogs.set(index, log);
                long savedAt = session == null ? System.currentTimeMillis() : session.savedAt();
                LocalTime end = session == null && selectedEnd == null
                        ? LocalTime.now().withSecond(0).withNano(0) : time.end();
                var updated = new Training.Session(id, time.date(), savedAt, time.start(), end, updatedLogs);
                if (app.save(app.store.data().withSession(updated))) {
                    if (historyBack == null) sessionId = id;
                    app.toast("已保存 · " + sets.size() + " 组");
                    dialog.dismiss();
                }
            });
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
    }

    private static String endText(LocalTime start, LocalTime end) {
        return "结束时间 " + (end.isBefore(start) ? "次日 " : "") + TIME.format(end);
    }

    private void updateFavorite(TextView star, Training.Exercise exercise) {
        boolean favorite = app.store.data().favoriteExercises().contains(exercise);
        star.setText(favorite ? "★" : "☆");
        star.setTextColor(favorite ? ui.accent : ui.muted);
        star.setTextSize(24);
        star.setSelected(favorite);
        star.setContentDescription((favorite ? "取消收藏 " : "收藏 ") + exercise.label);
    }

    private void addGroup(LinearLayout groups, List<GroupFields> inputs, Training.Exercise exercise,
                          Training.SetRecord initial, int count) {
        GroupFields fields = new GroupFields(exercise.kind, initial, count);
        LinearLayout card = ui.card();
        LinearLayout row = ui.row();
        row.addView(ui.text("正式组", 15, ui.ink, true), new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(ui.chip("移除", false, () -> {
            if (inputs.size() > 1) {
                inputs.remove(fields);
                groups.removeView(card);
            }
        }));
        card.addView(row);
        fields.render(card);
        inputs.add(fields);
        groups.addView(card);
        ui.gap(card, 5);
    }

    private final class GroupFields {
        final EditText count;
        final EditText first;
        final EditText second;
        final EditText minutes;
        final EditText seconds;

        GroupFields(Training.Kind kind, Training.SetRecord initial, int quantity) {
            count = ui.field("组数", Integer.toString(quantity), INTEGER, 3);
            if (kind == Training.Kind.WEIGHT || kind == Training.Kind.BODYWEIGHT) {
                Training.WorkSet work = (Training.WorkSet) initial;
                String weight = work == null ? "" : Ui.weight(work.kg());
                first = ui.field(kind == Training.Kind.BODYWEIGHT ? "外加重量（kg）" : "重量（kg）", weight, NUMBER, 16);
                second = ui.field("次数", work == null ? "" : Integer.toString(work.reps()), INTEGER, 3);
                minutes = null;
                seconds = null;
            } else {
                Training.InclineSet incline = kind == Training.Kind.INCLINE ? (Training.InclineSet) initial : null;
                Training.TimedSet timed = incline != null ? incline.duration()
                        : kind == Training.Kind.INCLINE ? null : (Training.TimedSet) initial;
                first = kind == Training.Kind.INCLINE
                        ? ui.field("坡度（%）", incline == null ? "" : Ui.weight(incline.grade()), NUMBER, 16) : null;
                second = kind == Training.Kind.INCLINE
                        ? ui.field("速度（km/h）", incline == null ? "" : Ui.weight(incline.speed()), NUMBER, 16) : null;
                boolean ellipse = kind == Training.Kind.ELLIPTICAL;
                minutes = ui.field("分钟", timed == null ? "" : ellipse ? Ui.number(timed.seconds() / 60d)
                        : Integer.toString(timed.seconds() / 60), ellipse ? NUMBER : INTEGER, 8);
                seconds = ellipse ? null : ui.field("秒", timed == null ? "" : Integer.toString(timed.seconds() % 60), INTEGER, 2);
            }
        }

        void render(LinearLayout card) {
            LinearLayout row = ui.row();
            field(row, count);
            if (first != null && minutes == null) {
                field(row, first);
                field(row, second);
            }
            card.addView(row);
            if (minutes == null) return;
            if (first != null) {
                LinearLayout incline = ui.row();
                field(incline, first);
                field(incline, second);
                ui.gap(card, 5);
                card.addView(incline);
            }
            LinearLayout time = ui.row();
            field(time, minutes);
            if (seconds != null) field(time, seconds);
            ui.gap(card, 5);
            card.addView(time);
        }

        int quantity() {
            return (int) value(count, 1, MAX_SETS, true, false);
        }

        Training.SetRecord read(Training.Kind kind) {
            return switch (kind) {
                case WEIGHT, BODYWEIGHT -> new Training.WorkSet(
                        value(first, 0, 2000, false, kind == Training.Kind.BODYWEIGHT),
                        (int) value(second, 1, 999, true, false));
                case HOLD -> duration(false);
                case ELLIPTICAL -> duration(true);
                case INCLINE -> new Training.InclineSet(value(first, 0, 100, false, false),
                        value(second, .01, 100, false, false), duration(false));
            };
        }

        private Training.TimedSet duration(boolean fraction) {
            double min = value(minutes, 0, 1440, !fraction, !fraction);
            int sec = seconds == null ? 0 : (int) value(seconds, 0, 59, true, true);
            int total = (int) Math.round(min * 60) + sec;
            if (total < 1 || total > 86_400) {
                minutes.setError("请输入 1 秒至 24 小时");
                throw new IllegalArgumentException();
            }
            return new Training.TimedSet(total);
        }
    }

    private void field(LinearLayout row, EditText input) {
        if (row.getChildCount() > 0) ui.gap(row, 4);
        // A separate label stays visible after a value is entered.
        LinearLayout column = ui.column();
        TextView label = ui.text(input.getHint(), 12, ui.muted, false);
        if (input.getId() == View.NO_ID) input.setId(View.generateViewId());
        label.setLabelFor(input.getId());
        column.addView(label);
        column.addView(input);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private static double value(EditText field, double min, double max, boolean integer, boolean optional) {
        try {
            String raw = field.getText().toString().strip();
            double value = optional && raw.isEmpty() ? 0 : integer ? Integer.parseInt(raw) : Ui.decimal(raw);
            if (value < min || value > max) throw new IllegalArgumentException();
            return value;
        } catch (IllegalArgumentException invalid) {
            field.setError("请输入 " + Ui.number(min) + "–" + Ui.number(max) + (integer ? " 的整数" : " 的数值"));
            field.requestFocus();
            throw invalid;
        }
    }

    private void analysis(LinearLayout body) {
        List<Training.Session> sessions = app.store.data().sessions();
        var recorded = java.util.EnumSet.noneOf(Training.Exercise.class);
        for (Training.Session session : sessions) for (Training.ExerciseLog log : session.exercises()) recorded.add(log.exercise());
        if (recorded.isEmpty()) ui.note(body, "记录训练后，这里会显示动作趋势。");
        for (Training.Exercise exercise : recorded) {
            LinearLayout card = ui.card();
            TextView title = ui.chip(exercise.label + " ›", false, () -> history(exercise));
            title.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(title);
            charts(card, exercise, Training.history(sessions, exercise));
            ui.addCard(body, card);
        }
    }

    private void history(Training.Exercise exercise) {
        app.screen("exercise/" + exercise.name(), exercise.label, exercise.partLabels, this::library, body -> {
            List<Training.History> history = Training.history(app.store.data().sessions(), exercise);
            charts(body, exercise, history);
            ui.heading(body, "历史记录");
            for (int i = history.size() - 1; i >= 0; i--) {
                Training.History point = history.get(i);
                LinearLayout card = ui.card();
                ui.heading(card, sessionTime(point.session()) + " · " + point.log().sets().size() + " 组");
                if (point.unweighted() != null) ui.note(card, "无负重最多 · " + point.unweighted().reps() + " 次");
                if (point.heaviest() != null) ui.note(card, "最重组 · " + describe(exercise, point.heaviest()));
                addSets(card, point.log());
                ui.click(card, ui.surface, 16, ui.line, () -> session(point.session(), () -> history(exercise)));
                ui.addCard(body, card);
            }
        });
    }

    private void charts(LinearLayout body, Training.Exercise exercise, List<Training.History> history) {
        for (TrendView.Chart chart : TrendView.charts(exercise, history, ui.dark)) {
            if (chart.series().isEmpty()) continue;
            ui.gap(body, 6);
            body.addView(ui.text(chart.label(), 14, ui.accent, true));
            HorizontalScrollView window = new HorizontalScrollView(app);
            window.setFillViewport(true);
            TrendView view = new TrendView(app, ui, chart);
            window.addView(view, new HorizontalScrollView.LayoutParams(view.minimumWidth(), ui.dp(125)));
            window.setOnScrollChangeListener((source, x, y, oldX, oldY) -> view.invalidate());
            body.addView(window);
            window.post(() -> window.scrollTo(view.getWidth(), 0));
            if (exercise.kind == Training.Kind.INCLINE) for (TrendView.Series series : chart.series()) {
                body.addView(ui.text("● " + series.label(), 13, series.color(), true));
            }
        }
    }

    void session(Training.Session session, Runnable back) {
        if (session == null) {
            back.run();
            return;
        }
        app.screen("session", "训练记录", sessionTime(session) + " · " + session.setCount() + " 个正式组",
                back, timingButton(() -> editTime(session, back)), body -> {
            for (Training.ExerciseLog log : session.exercises()) {
                LinearLayout card = ui.card();
                ui.heading(card, log.exercise().label + " · " + log.sets().size() + " 组");
                addSets(card, log);
                ui.click(card, ui.surface, 16, ui.line, () -> record(log.exercise(), session, back));
                ui.addCard(body, card);
            }
            body.addView(ui.button("继续这次训练", false, () -> {
                resetSession();
                sessionId = session.id();
                analysis = false;
                app.switchTab(MainActivity.Tab.TRAINING);
            }));
            ui.gap(body, 6);
            body.addView(ui.button("删除这次训练", ui.paper, ui.rust, () -> new AlertDialog.Builder(app)
                    .setTitle("删除这次训练？").setMessage("这次训练的所有正式组将从历史移除。")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                        if (app.save(app.store.data().withoutSession(session.id()))) {
                            if (session.id().equals(sessionId)) resetSession();
                            back.run();
                        }
                    }).show()));
        });
    }

    private static String sessionTime(Training.Session session) {
        if (session.start() == null) return session.date().toString();
        return session.date() + " · " + timeRange(session);
    }

    static String timeRange(Training.Session session) {
        return TIME.format(session.start()) + "–"
                + (session.overnight() ? "次日 " : "") + TIME.format(session.end());
    }

    private void addSets(LinearLayout target, Training.ExerciseLog log) {
        for (int index = 0; index < log.sets().size(); index++) {
            ui.note(target, "第 " + (index + 1) + " 组  ·  " + describe(log.exercise(), log.sets().get(index)));
        }
    }

    private static String describe(Training.Exercise exercise, Training.SetRecord set) {
        if (set instanceof Training.WorkSet work) {
            boolean bodyweight = exercise.kind == Training.Kind.BODYWEIGHT;
            if (bodyweight && work.kg() == 0) return "自重 × " + work.reps() + " 次";
            return (bodyweight ? "+" : "") + Ui.weight(work.kg()) + " kg × " + work.reps() + " 次";
        }
        if (set instanceof Training.InclineSet incline) {
            return Ui.weight(incline.grade()) + "% · " + Ui.weight(incline.speed()) + " km/h · "
                    + durationText(incline.duration().seconds());
        }
        int seconds = ((Training.TimedSet) set).seconds();
        return exercise.kind == Training.Kind.ELLIPTICAL ? Ui.number(seconds / 60d) + " 分钟" : durationText(seconds);
    }

    private static String durationText(int seconds) {
        return (seconds / 60) + " 分 " + (seconds % 60) + " 秒";
    }
}
