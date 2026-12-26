package com.fittee.app;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Locale;

final class CalendarPage {
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuu年 M月", Locale.CHINA);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA);
    private final MainActivity app;
    private final Ui ui;
    private LocalDate selected;
    private YearMonth month;

    CalendarPage(MainActivity app, Ui ui, Bundle state) {
        this.app = app;
        this.ui = ui;
        selected = state == null ? LocalDate.now() : LocalDate.parse(state.getString("date", LocalDate.now().toString()));
        month = state == null ? YearMonth.from(selected) : YearMonth.parse(state.getString("month", YearMonth.from(selected).toString()));
    }

    void saveState(Bundle state) {
        state.putString("date", selected.toString());
        state.putString("month", month.toString());
    }

    void select(LocalDate date) {
        selected = date;
        month = YearMonth.from(date);
    }

    void show() {
        app.screen("calendar", "Fittee", "训练日历", null, body -> {
            LocalDate today = LocalDate.now();
            Backup.Data data = app.store.data();
            LinearLayout calendar = ui.card();
            ui.pad(calendar, 7, 8);
            LinearLayout monthBar = ui.row();
            monthBar.addView(arrow("back", "上个月", () -> changeMonth(-1)), new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            TextView title = ui.text(MONTH.format(month), 19, Ui.INK, true);
            title.setGravity(Gravity.CENTER);
            monthBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            monthBar.addView(arrow("next", "下个月", () -> changeMonth(1)), new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            calendar.addView(monthBar);
            ui.gap(calendar, 5);
            LinearLayout weekdays = ui.row();
            String[] days = data.mondayFirst() ? new String[]{"一", "二", "三", "四", "五", "六", "日"}
                    : new String[]{"日", "一", "二", "三", "四", "五", "六"};
            for (String day : days) {
                TextView weekday = ui.text(day, 12, Ui.MUTED, false);
                weekday.setGravity(Gravity.CENTER);
                weekdays.addView(weekday, new LinearLayout.LayoutParams(0, ui.dp(25), 1));
            }
            calendar.addView(weekdays);
            LocalDate first = month.atDay(1);
            int offset = (first.getDayOfWeek().getValue() + (data.mondayFirst() ? 6 : 0)) % 7;
            int weeks = (offset + month.lengthOfMonth() + 6) / 7;
            for (int week = 0; week < weeks; week++) {
                LinearLayout row = ui.row();
                for (int column = 0; column < 7; column++) {
                    LocalDate date = first.plusDays(week * 7 + column - offset);
                    View cell = YearMonth.from(date).equals(month) ? cell(date, today, data.days().get(date)) : new View(app);
                    LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
                    slot.setMargins(ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1));
                    row.addView(cell, slot);
                }
                calendar.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(62)));
            }
            ui.addCard(body, calendar);
            selectedDay(body, data, today);
        });
    }

    private View arrow(String glyph, String label, Runnable action) {
        LinearLayout hit = ui.row();
        hit.setGravity(Gravity.CENTER);
        hit.addView(new Ui.Glyph(app, glyph, Ui.INK), new LinearLayout.LayoutParams(ui.dp(21), ui.dp(21)));
        hit.setContentDescription(label);
        ui.click(hit, Ui.SAGE, 10, 0, action);
        return hit;
    }

    private void changeMonth(int amount) {
        YearMonth next = month.plusMonths(amount);
        if (next.getYear() < 1900 || next.getYear() > 9999) return;
        month = next;
        selected = month.atDay(Math.min(selected.getDayOfMonth(), month.lengthOfMonth()));
        show();
    }

    private View cell(LocalDate date, LocalDate today, Backup.Day day) {
        LinearLayout cell = ui.column();
        cell.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, ui.dp(3), 0, ui.dp(1));
        boolean active = date.equals(selected);
        boolean current = date.equals(today);
        int fg = active ? Ui.SURFACE : Ui.INK;
        TextView number = ui.text(Integer.toString(date.getDayOfMonth()), 14, fg, current || active);
        number.setGravity(Gravity.CENTER);
        cell.addView(number, new LinearLayout.LayoutParams(-1, -2));
        String weight = day == null || day.weight() == null ? "" : Ui.number(day.weight());
        StringBuilder shortParts = new StringBuilder();
        ArrayList<String> fullParts = new ArrayList<>();
        if (day != null) for (Training.Part part : Training.Part.values()) {
            if (!day.parts().contains(part)) continue;
            if (shortParts.length() == 4) shortParts.append('\n');
            shortParts.append(part.label.charAt(0));
            fullParts.add(part.label);
        }
        if (!weight.isEmpty()) {
            TextView kg = ui.text(weight, 10, active ? Ui.CITRON : Ui.FOREST, true);
            kg.setGravity(Gravity.CENTER);
            kg.setSingleLine(true);
            cell.addView(kg, new LinearLayout.LayoutParams(-1, -2));
        }
        if (shortParts.length() > 0) {
            TextView tags = ui.text(shortParts, 9, fg, false);
            tags.setGravity(Gravity.CENTER);
            tags.setIncludeFontPadding(false);
            cell.addView(tags, new LinearLayout.LayoutParams(-1, -2));
        }
        cell.setContentDescription(date + (current ? "，今天" : "") + (weight.isEmpty() ? "" : "，" + weight + " kg")
                + (fullParts.isEmpty() ? "" : "，训练部位 " + String.join("、", fullParts)));
        cell.setSelected(active);
        ui.click(cell, active ? Ui.FOREST : current ? Ui.SAGE : Ui.SURFACE, 8, 0, () -> {
            selected = date;
            show();
        });
        return cell;
    }

    private void selectedDay(LinearLayout body, Backup.Data data, LocalDate today) {
        LinearLayout card = ui.card();
        LinearLayout top = ui.row();
        String label = selected.equals(today) ? "今天 · " + DAY.format(selected) : DAY.format(selected);
        top.addView(ui.text(label, 17, Ui.INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        if (!selected.equals(today)) top.addView(ui.chip("回到今天", false, () -> { select(today); show(); }));
        card.addView(top);
        Backup.Day day = data.days().getOrDefault(selected, new Backup.Day(null, EnumSet.noneOf(Training.Part.class)));
        ArrayList<String> parts = new ArrayList<>();
        for (Training.Part part : Training.Part.values()) if (day.parts().contains(part)) parts.add(part.label);
        ui.note(card, (day.weight() == null ? "体重未记录" : "体重 " + Ui.weight(day.weight()) + " kg")
                + "  ·  " + (parts.isEmpty() ? "部位未选择" : String.join("、", parts)));
        ui.gap(card, 10);
        LinearLayout actions = ui.row();
        actions.addView(ui.button("体重与部位", false, this::edit), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(actions, 8);
        actions.addView(ui.button("记录训练", true, () -> app.training.startFromCalendar(selected)),
                new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(actions);
        ui.addCard(body, card);

        var sessions = new ArrayList<>(data.sessions());
        sessions.removeIf(session -> !session.date().equals(selected));
        sessions.sort(java.util.Comparator.comparingLong(Training.Session::savedAt).reversed());
        if (!sessions.isEmpty()) ui.heading(body, "当天训练");
        for (Training.Session session : sessions) {
            LinearLayout row = ui.card();
            ArrayList<String> names = new ArrayList<>();
            for (Training.ExerciseLog log : session.exercises()) names.add(log.exercise().label);
            row.addView(ui.text(String.join("、", names), 16, Ui.INK, true));
            ui.note(row, session.exercises().size() + " 个动作 · " + session.setCount() + " 个正式组");
            ui.click(row, Ui.SURFACE, 16, Ui.LINE, () -> app.training.session(session, this::show));
            ui.addCard(body, row);
        }
    }

    private void edit() {
        LocalDate date = selected;
        Backup.Day current = app.store.data().days().getOrDefault(date,
                new Backup.Day(null, EnumSet.noneOf(Training.Part.class)));
        LinearLayout fields = ui.column();
        ui.pad(fields, 21, 3);
        EditText weight = ui.field("体重（kg，可留空）", current.weight() == null ? "" : Ui.weight(current.weight()),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 16);
        fields.addView(weight);
        ui.gap(fields, 9);
        ui.note(fields, "手动选择训练部位（可多选）");
        ArrayList<CheckBox> checks = new ArrayList<>();
        LinearLayout row = null;
        for (Training.Part part : Training.Part.values()) {
            if (checks.size() % 3 == 0) {
                row = ui.row();
                fields.addView(row);
            }
            CheckBox check = new CheckBox(app);
            check.setText(part.label);
            check.setChecked(current.parts().contains(part));
            check.setMinimumHeight(ui.dp(46));
            row.addView(check, new LinearLayout.LayoutParams(0, -2, 1));
            checks.add(check);
        }
        AlertDialog dialog = new AlertDialog.Builder(app).setTitle(date + " · 体重与部位")
                .setView(fields).setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            try {
                String text = weight.getText().toString().strip();
                Double value = text.isEmpty() ? null : Ui.decimal(text);
                if (value != null && (value < 1 || value > 700)) throw new IllegalArgumentException();
                EnumSet<Training.Part> parts = EnumSet.noneOf(Training.Part.class);
                for (Training.Part part : Training.Part.values()) if (checks.get(part.ordinal()).isChecked()) parts.add(part);
                if (app.save(app.store.data().withDay(date, new Backup.Day(value, parts)))) {
                    dialog.dismiss();
                    show();
                }
            } catch (IllegalArgumentException invalid) {
                weight.setError("请输入 1–700 kg 的有效体重");
            }
        }));
        dialog.show();
    }
}
