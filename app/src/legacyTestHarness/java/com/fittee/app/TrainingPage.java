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
import android.widget.FrameLayout;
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

    private final LegacyActivity app;
    private final Ui ui;
    private LocalDate selectedDate;
    private LocalTime selectedStart;
    private LocalTime selectedEnd;
    private String sessionId;
    private boolean analysis;
    private String filter = "";
    private int filterScrollX;
    private Training.Exercise historyExercise;
    private Bundle oldState;
    AlertDialog activeDialog;

    TrainingPage(LegacyActivity app, Ui ui, Bundle state) {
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
        filterScrollX = Math.max(0, state.getInt("exerciseFilterScrollX", 0));
        String history = state.getString("historyExercise");
        if (history != null) historyExercise = Training.Exercise.valueOf(history);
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
        state.putInt("exerciseFilterScrollX", filterScrollX);
        if (historyExercise != null) state.putString("historyExercise", historyExercise.name());
    }

    void resume(String page) {
        if (page == null) return;
        String prefix = "exercise/";
        if (page.startsWith(prefix)) {
            history(Training.Exercise.valueOf(page.substring(prefix.length())),
                    app.returnTo(LegacyActivity.Tab.TRAINING, "analysis", this::library));
        } else if (page.startsWith("session/") && historyExercise != null && analysis) {
            Training.Exercise exercise = historyExercise;
            Runnable back = app.returnTo(LegacyActivity.Tab.TRAINING, "analysis", this::library);
            history(exercise, back);
            resumeSession(page, LegacyActivity.Tab.TRAINING, "exercise/" + exercise.name(), () -> history(exercise, back));
        }
    }

    void resumeSession(String page, LegacyActivity.Tab tab, String origin, Runnable showOrigin) {
        String prefix = "session/";
        if (page == null || !page.startsWith(prefix)) return;
        Training.Session session = findSession(page.substring(prefix.length()));
        if (session != null) session(session, app.returnTo(tab, origin, showOrigin));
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
        ui.pad(hit, 12, 0);
        ImageView clock = new ImageView(app);
        clock.setImageResource(R.drawable.fitness_clock);
        clock.setColorFilter(ui.ink);
        clock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hit.addView(clock, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        ui.gap(hit, 5);
        hit.addView(ui.text(app.getString(R.string.training_timing_action), 13, ui.ink, true));
        hit.setContentDescription(app.getString(R.string.training_timing));
        ui.clickGlass(hit, LiquidGlass.Tier.HEADER_PILL, -1, false, open);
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
        String originPage = app.page;
        int anchorScroll = app.currentScrollY();
        Timing[] choice = {timing(session)};
        LinearLayout form = ui.column();
        ui.pad(form, 20, 10);
        TextView date = ui.chip("", false, () -> {});
        form.addView(date);
        ui.gap(form, 10);
        LinearLayout times = ui.row();
        times.setBaselineAligned(false);
        TextView start = ui.button("", ui.forest, Color.WHITE, () -> {});
        TextView end = ui.button("", ui.sage, ui.ink, () -> {});
        ui.pad(start, 6, 8);
        ui.pad(end, 6, 8);
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(0, -1, 1);
        LinearLayout.LayoutParams endParams = new LinearLayout.LayoutParams(0, -1, 1);
        endParams.setMarginStart(ui.dp(8));
        times.addView(start, startParams);
        times.addView(end, endParams);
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
            ui.gap(form, 8);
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
        activeDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        ui.showDialog(dialog, () -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Timing selected = choice[0];
            if (session == null) {
                selectedDate = selected.date();
                selectedStart = selected.start();
                selectedEnd = selected.end();
            } else {
                var updated = new Training.Session(session.id(), selected.date(), session.savedAt(),
                        selected.start(), selected.end(), session.exercises());
                if (!app.save(app.store.data().withSession(updated))) return;
                if (historyBack != null) {
                    app.rememberScroll(originPage, anchorScroll);
                    session(updated, historyBack);
                }
            }
            dialog.dismiss();
        }));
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
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> filterScrollX = Math.max(0, x));
        LinearLayout row = ui.row();
        TextView activeChip = null;
        activeChip = addFilterChip(row, "", "全部", activeChip);
        activeChip = addFilterChip(row, "favorite", "收藏", activeChip);
        for (Training.Part part : Training.Part.values()) {
            if (part != Training.Part.ARMS) activeChip = addFilterChip(row, part.name(), part.label, activeChip);
        }
        scroll.addView(row);
        body.addView(scroll);
        TextView reveal = activeChip;
        if (filterScrollX > 0) {
            scroll.post(() -> scroll.scrollTo(filterScrollX, 0));
        } else if (reveal != null && !filter.isEmpty()) {
            scroll.post(() -> scroll.scrollTo(Math.max(0, reveal.getRight() - scroll.getWidth()), 0));
        }
        ui.gap(body, 10);
    }

    private TextView addFilterChip(LinearLayout row, String key, String label, TextView activeChip) {
        if (row.getChildCount() > 0) ui.gap(row, 6);
        TextView chip = ui.chip(label, key.equals(filter), () -> {
            if (key.equals(filter)) return;
            filter = key;
            app.resetScroll("library");
            library();
        });
        row.addView(chip);
        return key.equals(filter) ? chip : activeChip;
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
        for (int i = 0; i < visible.size(); i += 3) {
            LinearLayout row = ui.row();
            row.setBaselineAligned(false);
            int rowEnd = Math.min(i + 3, visible.size());
            for (int j = i; j < rowEnd; j++) {
                Training.Exercise exercise = visible.get(j);
                LinearLayout card = ui.compactCard();
                card.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                FrameLayout well = new FrameLayout(app);
                well.setBackground(new LiquidGlass.GlassDrawable(ui, LiquidGlass.Tier.FIELD, 12));
                ExerciseArt art = new ExerciseArt(app, exercise, ui);
                well.addView(art, new FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.CENTER));
                if (favorites.contains(exercise)) {
                    TextView star = ui.text("★", 12, ui.starActive, true);
                    star.setContentDescription("已收藏");
                    star.setPadding(0, ui.dp(2), ui.dp(5), 0);
                    well.addView(star, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
                }
                card.addView(well, new LinearLayout.LayoutParams(-1, ui.dp(48)));
                ui.gap(card, 6);
                TextView name = ui.text(exercise.label, 12, ui.ink, true);
                name.setGravity(Gravity.CENTER_HORIZONTAL);
                name.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                name.setLineSpacing(ui.dp(1), 1f);
                card.addView(name, new LinearLayout.LayoutParams(-1, -2));
                ui.gap(card, 2);
                TextView parts = ui.text(exercise.partLabels, 11, ui.muted, false);
                parts.setGravity(Gravity.CENTER_HORIZONTAL);
                parts.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
                card.addView(parts, new LinearLayout.LayoutParams(-1, -2));
                ui.clickGlass(card, LiquidGlass.Tier.CARD_COMPACT, 18, false,
                        () -> record(exercise, currentSession(), null));
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
                if (j > i) slot.setMarginStart(ui.dp(8));
                row.addView(card, slot);
            }
            for (int pad = rowEnd - i; pad < 3; pad++) {
                LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
                slot.setMarginStart(ui.dp(8));
                row.addView(new View(app), slot);
            }
            body.addView(row);
            ui.gap(body, 8);
        }
    }

    private void record(Training.Exercise exercise, Training.Session session, Runnable historyBack) {
        String originPage = app.page;
        int anchorScroll = app.currentScrollY();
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
        List<SetFields> inputs = new ArrayList<>();
        if (existing.isEmpty()) addSet(groups, inputs, exercise, null);
        else {
            for (Training.SetRecord set : existing) {
                addSet(groups, inputs, exercise, set);
            }
        }
        renumberSets(inputs);
        // Clear visual gap between set cards and the add button.
        ui.gap(form, 14);
        form.addView(ui.button("添加正式组", false, () -> {
            if (inputs.size() >= MAX_SETS) {
                app.toast("每个动作最多 200 组");
                return;
            }
            addSet(groups, inputs, exercise, null);
            renumberSets(inputs);
            scroll.post(() -> scroll.smoothScrollBy(0, ui.dp(140)));
        }));
        var builder = new AlertDialog.Builder(app).setCustomTitle(title).setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存记录", null);
        if (!exercise.legacy) builder.setNeutralButton("☆", null);
        AlertDialog dialog = builder.create();
        activeDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (activeDialog == dialog) activeDialog = null;
            app.hideKeyboard();
            app.rememberScroll(originPage, anchorScroll);
            if (historyBack == null) library();
            else session(findSession(id), historyBack);
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        ui.showDialog(dialog, () -> {
            TextView star = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (!exercise.legacy && star != null) {
                star.setBackground(LiquidGlass.borderlessRipple(ui));
                star.setMinWidth(ui.dp(48));
                star.setMinimumWidth(ui.dp(48));
                star.setMinHeight(ui.dp(48));
                star.setMinimumHeight(ui.dp(48));
                star.setPadding(0, 0, 0, 0);
                updateFavorite(star, exercise);
                star.setOnClickListener(view -> {
                    if (app.save(app.store.data().toggleExercise(exercise))) updateFavorite(star, exercise);
                });
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                List<Training.SetRecord> sets = new ArrayList<>();
                for (SetFields fields : inputs) {
                    try {
                        sets.add(fields.read(exercise.kind));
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
    }

    private static String endText(LocalTime start, LocalTime end) {
        return "结束时间 " + (end.isBefore(start) ? "次日 " : "") + TIME.format(end);
    }

    private void updateFavorite(TextView star, Training.Exercise exercise) {
        boolean favorite = app.store.data().favoriteExercises().contains(exercise);
        star.setText(favorite ? "★" : "☆");
        star.setTextColor(favorite ? ui.starActive : ui.muted);
        star.setTextSize(24);
        star.setSelected(favorite);
        star.setContentDescription((favorite ? "取消收藏 " : "收藏 ") + exercise.label);
    }

    private void addSet(LinearLayout groups, List<SetFields> inputs, Training.Exercise exercise,
                        Training.SetRecord initial) {
        LinearLayout card = ui.compactCard();
        ui.pad(card, 12, 10);
        LinearLayout header = ui.row();
        TextView heading = ui.text("", 15, ui.ink, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        SetFields[] holder = new SetFields[1];
        LinearLayout remove = ui.borderlessIcon(new Ui.Glyph(app, "close", ui.muted), 44, "", () -> {
            if (inputs.size() > 1 && holder[0] != null) {
                inputs.remove(holder[0]);
                groups.removeView(card);
                renumberSets(inputs);
            }
        });
        header.addView(remove, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
        card.addView(header);
        SetFields fields = new SetFields(exercise.kind, initial, heading, remove);
        holder[0] = fields;
        fields.render(card);
        inputs.add(fields);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = ui.dp(10);
        groups.addView(card, cardParams);
    }

    private static void renumberSets(List<SetFields> inputs) {
        boolean canRemove = inputs.size() > 1;
        for (int i = 0; i < inputs.size(); i++) {
            SetFields item = inputs.get(i);
            String numberLabel = "第" + (i + 1) + "组";
            item.heading.setText(numberLabel);
            item.remove.setContentDescription("移除" + numberLabel);
            item.remove.setEnabled(canRemove);
            item.remove.setAlpha(canRemove ? 1f : 0.3f);
        }
    }

    private final class SetFields {
        final TextView heading;
        final View remove;
        final String firstLabel;
        final String secondLabel;
        final String minutesLabel;
        final String secondsLabel;
        final EditText first;
        final EditText second;
        final EditText minutes;
        final EditText seconds;

        SetFields(Training.Kind kind, Training.SetRecord initial, TextView heading, View remove) {
            this.heading = heading;
            this.remove = remove;
            if (kind == Training.Kind.WEIGHT || kind == Training.Kind.BODYWEIGHT) {
                Training.WorkSet work = (Training.WorkSet) initial;
                String weight = work == null ? "" : Ui.weight(work.kg());
                firstLabel = kind == Training.Kind.BODYWEIGHT ? "外加重量（kg）" : "重量（kg）";
                secondLabel = "次数";
                minutesLabel = null;
                secondsLabel = null;
                first = centeredField(weight, NUMBER, 16);
                second = centeredField(work == null ? "" : Integer.toString(work.reps()), INTEGER, 3);
                minutes = null;
                seconds = null;
            } else {
                Training.InclineSet incline = kind == Training.Kind.INCLINE ? (Training.InclineSet) initial : null;
                Training.TimedSet timed = incline != null ? incline.duration()
                        : kind == Training.Kind.INCLINE ? null : (Training.TimedSet) initial;
                firstLabel = kind == Training.Kind.INCLINE ? "坡度（%）" : null;
                secondLabel = kind == Training.Kind.INCLINE ? "速度（km/h）" : null;
                first = kind == Training.Kind.INCLINE
                        ? centeredField(incline == null ? "" : Ui.weight(incline.grade()), NUMBER, 16) : null;
                second = kind == Training.Kind.INCLINE
                        ? centeredField(incline == null ? "" : Ui.weight(incline.speed()), NUMBER, 16) : null;
                boolean ellipse = kind == Training.Kind.ELLIPTICAL;
                minutesLabel = "分钟";
                secondsLabel = ellipse ? null : "秒";
                minutes = centeredField(timed == null ? "" : ellipse ? Ui.number(timed.seconds() / 60d)
                        : Integer.toString(timed.seconds() / 60), ellipse ? NUMBER : INTEGER, 8);
                seconds = ellipse ? null : centeredField(timed == null ? "" : Integer.toString(timed.seconds() % 60), INTEGER, 2);
            }
        }

        private EditText centeredField(String initial, int type, int maxLength) {
            EditText input = ui.field("", initial, type, maxLength);
            input.setGravity(Gravity.CENTER);
            input.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            return input;
        }

        void render(LinearLayout card) {
            if (minutes == null) {
                LinearLayout row = ui.row();
                field(row, firstLabel, first);
                field(row, secondLabel, second);
                card.addView(row);
                return;
            }
            if (first != null) {
                LinearLayout incline = ui.row();
                field(incline, firstLabel, first);
                field(incline, secondLabel, second);
                card.addView(incline);
                ui.gap(card, 6);
            }
            LinearLayout time = ui.row();
            field(time, minutesLabel, minutes);
            if (seconds != null) field(time, secondsLabel, seconds);
            card.addView(time);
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

    private void field(LinearLayout row, String title, EditText input) {
        if (row.getChildCount() > 0) ui.gap(row, 8);
        LinearLayout column = ui.column();
        TextView label = ui.text(title, 12, ui.muted, false);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        if (input.getId() == View.NO_ID) input.setId(View.generateViewId());
        label.setLabelFor(input.getId());
        column.addView(label, new LinearLayout.LayoutParams(-1, -2));
        ui.gap(column, 4);
        column.addView(input, new LinearLayout.LayoutParams(-1, -2));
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
            TextView title = ui.chip(exercise.label + " ›", false, () -> {
                app.resetSecondaryScroll("exercise/" + exercise.name());
                history(exercise, app.returnTo(LegacyActivity.Tab.TRAINING, "analysis", this::library));
            });
            title.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(title);
            charts(card, exercise, Training.history(sessions, exercise));
            ui.addCard(body, card);
        }
    }

    private void history(Training.Exercise exercise, Runnable back) {
        historyExercise = exercise;
        String id = "exercise/" + exercise.name();
        app.screen(id, exercise.label, exercise.partLabels, back, body -> {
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
                ui.clickGlass(card, LiquidGlass.Tier.CARD, 20, true, () -> {
                    app.resetSecondaryScroll("session/" + point.session().id());
                    session(point.session(), app.returnTo(LegacyActivity.Tab.TRAINING, id,
                            () -> history(exercise, back)));
                });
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
        app.screen("session/" + session.id(), "训练记录", sessionTime(session) + " · " + session.setCount() + " 个正式组",
                back, timingButton(() -> editTime(session, back)), body -> {
            for (Training.ExerciseLog log : session.exercises()) {
                LinearLayout card = ui.card();
                ui.heading(card, log.exercise().label + " · " + log.sets().size() + " 组");
                addSets(card, log);
                ui.clickGlass(card, LiquidGlass.Tier.CARD, 20, true, () -> record(log.exercise(), session, back));
                ui.addCard(body, card);
            }
            body.addView(ui.button("继续这次训练", false, () -> {
                resetSession();
                sessionId = session.id();
                analysis = false;
                app.switchTab(LegacyActivity.Tab.TRAINING);
            }));
            ui.gap(body, 8);
            body.addView(ui.button("删除这次训练", ui.paper, ui.rust, () -> ui.showDialog(new AlertDialog.Builder(app)
                    .setTitle("删除这次训练？").setMessage("这次训练的所有正式组将从历史移除。")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                        if (app.save(app.store.data().withoutSession(session.id()))) {
                            if (session.id().equals(sessionId)) resetSession();
                            back.run();
                        }
                    }).create())));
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
            ui.note(target, "第" + (index + 1) + "组 · " + describe(log.exercise(), log.sets().get(index)));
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
