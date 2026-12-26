package com.fittee.app;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

final class TrainingPage {
    private final MainActivity app;
    private final Ui ui;
    private final LinkedHashMap<Training.Exercise, ArrayList<Training.WorkSet>> draft = new LinkedHashMap<>();
    private LocalDate draftDate;

    TrainingPage(MainActivity app, Ui ui, Bundle state) {
        this.app = app;
        this.ui = ui;
        if (state == null || !state.containsKey("draftDate")) return;
        draftDate = LocalDate.parse(state.getString("draftDate"));
        String[] names = state.getStringArray("draftExercises");
        if (names == null) return;
        for (String name : names) {
            double[] weights = state.getDoubleArray("draftKg-" + name);
            int[] reps = state.getIntArray("draftReps-" + name);
            ArrayList<Training.WorkSet> sets = new ArrayList<>();
            for (int index = 0; index < reps.length; index++) sets.add(new Training.WorkSet(weights[index], reps[index]));
            draft.put(Training.Exercise.valueOf(name), sets);
        }
    }

    void saveState(Bundle state) {
        if (draftDate == null) return;
        state.putString("draftDate", draftDate.toString());
        state.putStringArray("draftExercises", draft.keySet().stream().map(Enum::name).toArray(String[]::new));
        for (var entry : draft.entrySet()) {
            String name = entry.getKey().name();
            state.putDoubleArray("draftKg-" + name, entry.getValue().stream().mapToDouble(Training.WorkSet::kg).toArray());
            state.putIntArray("draftReps-" + name, entry.getValue().stream().mapToInt(Training.WorkSet::reps).toArray());
        }
    }

    void resume(String page) {
        if (page == null) return;
        if ("draft".equals(page) && draftDate != null) showDraft();
        if (page.startsWith("sets/") && draftDate != null) {
            Training.Exercise exercise = Training.Exercise.valueOf(page.substring(5));
            if (draft.containsKey(exercise)) logExercise(exercise);
        }
        if (page.startsWith("exercise/")) history(Training.Exercise.valueOf(page.substring(9)));
    }

    void startFromCalendar(LocalDate date) {
        if (draftDate != null && !date.equals(draftDate) && !draft.isEmpty()) {
            new AlertDialog.Builder(app).setTitle("有一条训练草稿")
                    .setMessage("当前草稿日期为 " + draftDate + "。可以继续原草稿，或把它移到 " + date + "。")
                    .setNegativeButton("取消", null)
                    .setNeutralButton("继续原草稿", (dialog, which) -> openTrainingTab())
                    .setPositiveButton("移到这一天", (dialog, which) -> {
                        draftDate = date;
                        openTrainingTab();
                    }).show();
            return;
        }
        draftDate = date;
        openTrainingTab();
    }

    private void openTrainingTab() {
        app.switchTab(MainActivity.Tab.TRAINING);
        showDraft();
    }

    void library() {
        app.screen("library", "训练", null, null, body -> {
            LinearLayout hero = ui.column();
            ui.pad(hero, 18, 15);
            hero.setBackground(ui.shape(Ui.FOREST, 18, 0));
            if (draftDate == null) {
                hero.addView(ui.text("记录正式组", 22, Ui.SURFACE, true));
                hero.addView(ui.text("逐组填写重量与次数，随时查看上次表现。", 14, Ui.CITRON, false));
            } else {
                hero.addView(ui.text("继续训练", 22, Ui.SURFACE, true));
                hero.addView(ui.text(draftDate + " · " + draft.size() + " 个动作 · " + count() + " 个正式组",
                        14, Ui.CITRON, false));
            }
            ui.gap(hero, 11);
            hero.addView(ui.button(draftDate == null ? "开始训练" : "打开训练草稿", Ui.CITRON, Ui.INK, () -> {
                if (draftDate == null) draftDate = LocalDate.now();
                showDraft();
            }));
            ui.addCard(body, hero);
            ui.gap(body, 4);
            ui.heading(body, "动作库");
            cards(body, false);
        });
    }

    private void cards(LinearLayout body, boolean picker) {
        Training.Exercise[] exercises = Training.Exercise.values();
        for (int i = 0; i < exercises.length; i += 2) {
            LinearLayout row = ui.row();
            row.setGravity(android.view.Gravity.TOP);
            for (int j = i; j < Math.min(i + 2, exercises.length); j++) {
                Training.Exercise exercise = exercises[j];
                if (j > i) ui.gap(row, 8);
                LinearLayout card = ui.card();
                ui.pad(card, 11, 10);
                ExerciseArt art = new ExerciseArt(app, exercise);
                art.setBackground(ui.shape(Ui.SAGE, 11, 0));
                card.addView(art, new LinearLayout.LayoutParams(-1, ui.dp(79)));
                ui.gap(card, 4);
                card.addView(ui.text(exercise.label, 15, Ui.INK, true));
                boolean added = picker && draft.containsKey(exercise);
                ui.note(card, exercise.part.label + (added ? " · 已加入" : exercise.bodyweight ? " · 自重" : ""));
                ui.click(card, Ui.SURFACE, 16, Ui.LINE, () -> {
                    if (picker) addExercise(exercise);
                    else history(exercise);
                });
                row.addView(card, new LinearLayout.LayoutParams(0, -2, 1));
            }
            body.addView(row, new LinearLayout.LayoutParams(-1, -2));
            ui.gap(body, 8);
        }
    }

    private void addExercise(Training.Exercise exercise) {
        if (draftDate == null) draftDate = LocalDate.now();
        draft.computeIfAbsent(exercise, ignored -> new ArrayList<>());
        logExercise(exercise);
    }

    private void showDraft() {
        app.screen("draft", "记录训练", draftDate + "  ·  " + count() + " 个正式组", this::library, body -> {
            body.addView(ui.button("更改训练日期", false, this::changeDate));
            ui.gap(body, 12);
            for (var entry : draft.entrySet()) {
                Training.Exercise exercise = entry.getKey();
                LinearLayout card = ui.card();
                LinearLayout row = ui.row();
                row.addView(ui.text(exercise.label, 17, Ui.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(ui.text(entry.getValue().size() + " 组  ›", 14, Ui.MUTED, false));
                card.addView(row);
                ui.click(card, Ui.SURFACE, 16, Ui.LINE, () -> logExercise(exercise));
                ui.addCard(body, card);
            }
            if (draft.isEmpty()) {
                LinearLayout empty = ui.card();
                ui.note(empty, "添加今天练过的动作，再逐组记录。补记时可先更改训练日期。");
                ui.addCard(body, empty);
            }
            body.addView(ui.button("添加动作", false, this::pickExercise));
            ui.gap(body, 8);
            body.addView(ui.button("保存训练", true, this::saveTraining));
            ui.gap(body, 8);
            body.addView(ui.button("丢弃草稿", Ui.PAPER, Ui.RUST, () -> new AlertDialog.Builder(app)
                    .setTitle("丢弃训练草稿？").setNegativeButton("继续记录", null)
                    .setPositiveButton("丢弃", (dialog, which) -> { clear(); library(); }).show()));
        });
    }

    private void changeDate() {
        DatePickerDialog dialog = new DatePickerDialog(app, (picker, year, month, day) -> {
            draftDate = LocalDate.of(year, month + 1, day);
            showDraft();
        }, draftDate.getYear(), draftDate.getMonthValue() - 1, draftDate.getDayOfMonth());
        dialog.getDatePicker().setMinDate(LocalDate.of(1900, 1, 1).atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant().toEpochMilli());
        dialog.getDatePicker().setMaxDate(LocalDate.of(9999, 12, 31).atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant().toEpochMilli());
        dialog.show();
    }

    private void pickExercise() {
        app.screen("picker", "添加动作", null, this::showDraft, body -> cards(body, true));
    }

    private void logExercise(Training.Exercise exercise) {
        ArrayList<Training.WorkSet> sets = draft.get(exercise);
        app.screen("sets/" + exercise.name(), exercise.label, draftDate + " · " + sets.size() + " 个正式组",
                this::showDraft, body -> {
            LinearLayout previousCard = ui.card();
            ui.heading(previousCard, "上一次记录");
            Training.History previous = Training.previous(app.store.data().sessions(), exercise, draftDate);
            if (previous == null) ui.note(previousCard, "此日期及之前还没有记录。");
            else {
                ui.note(previousCard, previous.session().date() + " · " + previous.log().sets().size() + " 组");
                addSets(previousCard, exercise, previous.log().sets());
            }
            ui.addCard(body, previousCard);
            ui.heading(body, "这次的正式组");
            for (int i = 0; i < sets.size(); i++) {
                int index = i;
                LinearLayout row = ui.card();
                row.addView(ui.text("第 " + (i + 1) + " 组  ·  " + describe(exercise, sets.get(i)), 15, Ui.INK, true));
                ui.click(row, Ui.SURFACE, 16, Ui.LINE, () -> setDialog(exercise, index));
                ui.addCard(body, row);
            }
            body.addView(ui.button("添加正式组", true, () -> {
                if (sets.size() < 200) setDialog(exercise, -1);
                else app.toast("每个动作最多 200 组");
            }));
            ui.gap(body, 8);
            body.addView(ui.button("完成这个动作", false, this::showDraft));
            ui.gap(body, 8);
            body.addView(ui.button("从草稿移除动作", Ui.PAPER, Ui.RUST, () -> new AlertDialog.Builder(app)
                    .setTitle("移除" + exercise.label + "？").setMessage("此动作在草稿中的正式组也会移除。")
                    .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> {
                        draft.remove(exercise);
                        showDraft();
                    }).show()));
        });
    }

    private void setDialog(Training.Exercise exercise, int index) {
        ArrayList<Training.WorkSet> sets = draft.get(exercise);
        Training.WorkSet initial = index >= 0 ? sets.get(index) : sets.isEmpty() ? null : sets.get(sets.size() - 1);
        LinearLayout fields = ui.column();
        ui.pad(fields, 21, 8);
        EditText weight = ui.field(exercise.bodyweight ? "外加重量（kg）" : "重量（kg）",
                initial == null || (exercise.bodyweight && initial.kg() == 0) ? "" : Ui.weight(initial.kg()),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 16);
        EditText reps = ui.field("次数", initial == null ? "" : Integer.toString(initial.reps()),
                InputType.TYPE_CLASS_NUMBER, 3);
        CheckBox weighted = new CheckBox(app);
        if (exercise.bodyweight) {
            weighted.setText("记录外加重量");
            weighted.setMinHeight(ui.dp(45));
            weighted.setChecked(initial != null && initial.kg() > 0);
            weight.setVisibility(weighted.isChecked() ? View.VISIBLE : View.GONE);
            weighted.setOnCheckedChangeListener((button, checked) -> weight.setVisibility(checked ? View.VISIBLE : View.GONE));
            fields.addView(weighted);
        }
        fields.addView(weight);
        ui.gap(fields, 7);
        fields.addView(reps);
        AlertDialog.Builder builder = new AlertDialog.Builder(app).setTitle(index < 0 ? "添加正式组" : "编辑第 " + (index + 1) + " 组")
                .setView(fields).setNegativeButton("取消", null).setPositiveButton("保存", null);
        if (index >= 0) builder.setNeutralButton("删除此组", (dialog, button) -> {
            sets.remove(index);
            logExercise(exercise);
        });
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            double kg = 0;
            if (!exercise.bodyweight || weighted.isChecked()) {
                try {
                    kg = Ui.decimal(weight.getText().toString().strip());
                    if (kg < 0 || kg > 2000 || (exercise.bodyweight && kg == 0)) throw new IllegalArgumentException();
                } catch (IllegalArgumentException invalid) {
                    weight.setError(exercise.bodyweight ? "外加重量须大于 0，且不超过 2000 kg" : "请输入 0–2000 kg");
                    return;
                }
            }
            int repetitions;
            try {
                repetitions = Integer.parseInt(reps.getText().toString().strip());
                if (repetitions < 1 || repetitions > 999) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                reps.setError("请输入 1–999 的整数");
                return;
            }
            var set = new Training.WorkSet(kg, repetitions);
            if (index < 0) sets.add(set);
            else sets.set(index, set);
            dialog.dismiss();
            logExercise(exercise);
        }));
        dialog.show();
    }

    private int count() {
        return draft.values().stream().mapToInt(List::size).sum();
    }

    private void saveTraining() {
        List<Training.ExerciseLog> logs = new ArrayList<>();
        for (var entry : draft.entrySet()) {
            if (entry.getValue().isEmpty()) {
                app.alert("还有动作没有记录", "请为「" + entry.getKey().label + "」添加正式组，或将它从草稿移除。");
                return;
            }
            logs.add(new Training.ExerciseLog(entry.getKey(), entry.getValue()));
        }
        if (logs.isEmpty()) {
            app.toast("请先添加动作和正式组");
            return;
        }
        var session = new Training.Session(UUID.randomUUID().toString(), draftDate, System.currentTimeMillis(), logs);
        if (app.save(app.store.data().withSession(session))) {
            clear();
            app.calendar.select(session.date());
            app.switchTab(MainActivity.Tab.CALENDAR);
            app.toast("训练已保存 · " + session.setCount() + " 组");
        }
    }

    private void clear() {
        draft.clear();
        draftDate = null;
    }

    void session(Training.Session session, Runnable back) {
        app.screen("session", "训练记录", session.date() + " · " + session.setCount() + " 个正式组", back, body -> {
            for (Training.ExerciseLog log : session.exercises()) {
                LinearLayout card = ui.card();
                ui.heading(card, log.exercise().label + " · " + log.sets().size() + " 组");
                addSets(card, log.exercise(), log.sets());
                ui.addCard(body, card);
            }
            body.addView(ui.button("删除这次训练", Ui.PAPER, Ui.RUST, () -> new AlertDialog.Builder(app)
                    .setTitle("删除这次训练？").setMessage("这次训练的所有正式组将从历史移除。")
                    .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, which) -> {
                        if (app.save(app.store.data().withoutSession(session.id()))) back.run();
                    }).show()));
        });
    }

    private void history(Training.Exercise exercise) {
        app.screen("exercise/" + exercise.name(), exercise.label,
                exercise.part.label + (exercise.bodyweight ? " · 自重动作" : ""), this::library, body -> {
            ExerciseArt art = new ExerciseArt(app, exercise);
            art.setBackground(ui.shape(Ui.SAGE, 15, 0));
            body.addView(art, new LinearLayout.LayoutParams(-1, ui.dp(109)));
            ui.gap(body, 9);
            body.addView(ui.button("加入训练", true, () -> addExercise(exercise)));
            ui.gap(body, 15);
            ui.heading(body, "趋势");
            List<Training.History> history = Training.history(app.store.data().sessions(), exercise);
            if (exercise.bodyweight) trend(body, history, true, "无负重 · 单组最多次数");
            trend(body, history, false, exercise.bodyweight ? "有负重 · 最重外加重量（kg）" : "最重正式组（kg）");
            ui.gap(body, 6);
            ui.heading(body, "历史记录");
            if (history.isEmpty()) ui.note(body, "保存训练后，正式组和趋势会显示在这里。");
            for (int index = history.size() - 1; index >= 0; index--) {
                Training.History point = history.get(index);
                LinearLayout item = ui.card();
                ui.heading(item, point.session().date() + " · " + point.log().sets().size() + " 组");
                if (point.unweighted() != null) ui.note(item, "无负重最多 · " + point.unweighted().reps() + " 次");
                if (point.heaviest() != null) ui.note(item, (exercise.bodyweight ? "最重外加 · " : "最重组 · ")
                        + describe(exercise, point.heaviest()));
                addSets(item, exercise, point.log().sets());
                ui.addCard(body, item);
            }
        });
    }

    private void trend(LinearLayout body, List<Training.History> history, boolean unweighted, String title) {
        LinearLayout card = ui.card();
        card.addView(ui.text(title, 15, Ui.INK, true));
        TrendView chart = new TrendView(app, ui, history, unweighted, title);
        if (chart.empty()) ui.note(card, "暂无记录");
        else card.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(110)));
        ui.addCard(body, card);
    }

    private void addSets(LinearLayout target, Training.Exercise exercise, List<Training.WorkSet> sets) {
        for (int index = 0; index < sets.size(); index++) {
            ui.note(target, "第 " + (index + 1) + " 组  ·  " + describe(exercise, sets.get(index)));
        }
    }

    private static String describe(Training.Exercise exercise, Training.WorkSet set) {
        if (exercise.bodyweight && set.kg() == 0) return "自重 × " + set.reps() + " 次";
        return (exercise.bodyweight ? "+" : "") + Ui.weight(set.kg()) + " kg × " + set.reps() + " 次";
    }
}
