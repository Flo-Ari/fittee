package com.fittee.app;

import android.os.Bundle;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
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
import java.util.Set;

final class CalendarPage {
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuu年 M月", Locale.CHINA);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA);
    private static final int LIGHT_PART = 0xfff7cfe4;
    private static final Backup.Day EMPTY = new Backup.Day(null, Set.of());
    private final LegacyActivity app;
    private final Ui ui;
    private final int weightColor;
    private final int partColor;
    private final WeightAnalysis weightAnalysis;
    private LocalDate selected;
    private YearMonth month;

    CalendarPage(LegacyActivity app, Ui ui, Bundle state) {
        this.app = app;
        this.ui = ui;
        weightColor = ui.dark ? 0xffa1ccfa : 0xff194e81;
        partColor = ui.dark ? 0xfff3accb : 0xff843958;
        weightAnalysis = new WeightAnalysis(app, ui, weightColor);
        selected = state == null ? LocalDate.now() : LocalDate.parse(state.getString("date", LocalDate.now().toString()));
        month = state == null ? YearMonth.from(selected) : YearMonth.parse(state.getString("month", YearMonth.from(selected).toString()));
        if (state != null) weightAnalysis.restoreState(state.getInt("weightPageEnd", -1));
    }

    void saveState(Bundle state) {
        state.putString("date", selected.toString());
        state.putString("month", month.toString());
        state.putInt("weightPageEnd", weightAnalysis.pageEnd());
    }

    private void select(LocalDate date) {
        selected = date;
        month = YearMonth.from(date);
        app.hideKeyboard();
        show();
    }

    void show() {
        LocalDate today = LocalDate.now();
        TextView goToday = ui.chip("回到今天", false, () -> select(today));
        if (selected.equals(today)) {
            goToday.setEnabled(false);
            goToday.setTextColor(ui.muted);
            goToday.setBackground(new LiquidGlass.GlassDrawable(ui, LiquidGlass.Tier.HEADER_PILL, -1));
            goToday.setAlpha(0.62f);
        } else {
            ui.clickGlass(goToday, LiquidGlass.Tier.HEADER_PILL, -1, false, () -> select(today));
            goToday.setTextColor(ui.ink);
            goToday.setAlpha(1f);
        }
        app.screen("calendar", "日历", null, null, goToday, body -> {
            Backup.Data data = app.store.data();
            var partsByDate = data.partsByDate();
            MonthGrid calendar = new MonthGrid();
            calendar.setOrientation(LinearLayout.VERTICAL);
            calendar.setBackground(new LiquidGlass.GlassDrawable(ui, LiquidGlass.Tier.CARD, 20));
            ui.pad(calendar, 8, 8);
            LinearLayout monthBar = ui.row();
            monthBar.addView(arrow("back", "上个月", () -> changeMonth(-1)), new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            TextView title = ui.text(MONTH.format(month), 18, ui.ink, true);
            title.setGravity(Gravity.CENTER);
            monthBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            monthBar.addView(arrow("next", "下个月", () -> changeMonth(1)), new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
            calendar.addView(monthBar);
            ui.gap(calendar, 2);
            LinearLayout weekdays = ui.row();
            String[] days = data.mondayFirst() ? new String[]{"一", "二", "三", "四", "五", "六", "日"}
                    : new String[]{"日", "一", "二", "三", "四", "五", "六"};
            for (String day : days) {
                TextView weekday = ui.text(day, 12, ui.muted, false);
                weekday.setGravity(Gravity.CENTER);
                weekdays.addView(weekday, new LinearLayout.LayoutParams(0, ui.dp(24), 1));
            }
            calendar.addView(weekdays);
            LocalDate first = month.atDay(1);
            int offset = (first.getDayOfWeek().getValue() + (data.mondayFirst() ? 6 : 0)) % 7;
            int weeks = (offset + month.lengthOfMonth() + 6) / 7;
            LinearLayout activeCell = null;
            for (int week = 0; week < weeks; week++) {
                LinearLayout row = ui.row();
                for (int column = 0; column < 7; column++) {
                    LocalDate date = first.plusDays(week * 7 + column - offset);
                    View cell = new View(app);
                    if (YearMonth.from(date).equals(month)) {
                        LinearLayout tile = ui.column();
                        renderCell(tile, date, today, data.days().getOrDefault(date, EMPTY),
                                partsByDate.getOrDefault(date, Set.of()));
                        if (date.equals(selected)) activeCell = tile;
                        cell = tile;
                    }
                    LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -1, 1);
                    slot.setMargins(ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1));
                    row.addView(cell, slot);
                }
                calendar.addView(row, new LinearLayout.LayoutParams(-1, ui.dp(56)));
            }
            body.addView(calendar);
            ui.gap(body, 10);
            LinearLayout analysisCard = ui.card();
            editDay(body, data.days().getOrDefault(selected, EMPTY), partsByDate.getOrDefault(selected, Set.of()),
                    today, activeCell, analysisCard);
            sessions(body, data);
            weightAnalysis.render(analysisCard, data);
            ui.addCard(body, analysisCard);
        });
    }

    private View arrow(String glyph, String label, Runnable action) {
        LinearLayout hit = ui.row();
        hit.setGravity(Gravity.CENTER);
        hit.addView(new Ui.Glyph(app, glyph, ui.ink), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        hit.setContentDescription(label);
        ui.clickGlass(hit, LiquidGlass.Tier.CAPSULE_IDLE, -1, false, action);
        return hit;
    }

    private void changeMonth(int amount) {
        YearMonth next = month.plusMonths(amount);
        if (next.getYear() < 1900 || next.getYear() > 9999) return;
        select(next.atDay(Math.min(selected.getDayOfMonth(), next.lengthOfMonth())));
    }

    private void renderCell(LinearLayout cell, LocalDate date, LocalDate today, Backup.Day day, Set<Training.Part> parts) {
        cell.removeAllViews();
        cell.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cell.setPadding(0, ui.dp(3), 0, ui.dp(2));
        boolean active = date.equals(selected);
        boolean current = date.equals(today);
        TextView number = ui.text(Integer.toString(date.getDayOfMonth()), 14, active ? Color.WHITE : ui.ink, current || active);
        number.setGravity(Gravity.CENTER);
        number.setIncludeFontPadding(false);
        cell.addView(number, new LinearLayout.LayoutParams(-1, -2));
        String weight = day.weight() == null ? "" : Ui.number(day.weight());
        StringBuilder shortParts = new StringBuilder();
        ArrayList<String> fullParts = new ArrayList<>();
        for (Training.Part part : Training.Part.values()) {
            if (!parts.contains(part)) continue;
            if (shortParts.length() == 5) shortParts.append('\n');
            shortParts.append(part.mark);
            fullParts.add(part.label);
        }
        if (!weight.isEmpty()) {
            TextView kg = ui.text(weight, 10, active ? ui.citron : weightColor, true);
            kg.setGravity(Gravity.CENTER);
            kg.setSingleLine(true);
            kg.setIncludeFontPadding(false);
            cell.addView(kg, new LinearLayout.LayoutParams(-1, -2));
        }
        if (shortParts.length() > 0) {
            TextView tags = ui.text(shortParts, 9, active ? LIGHT_PART : partColor, true);
            tags.setGravity(Gravity.CENTER);
            tags.setIncludeFontPadding(false);
            cell.addView(tags, new LinearLayout.LayoutParams(-1, -2));
        }
        cell.setContentDescription(date + (current ? "，今天" : "") + (weight.isEmpty() ? "" : "，" + weight + " kg")
                + (fullParts.isEmpty() ? "" : "，训练部位 " + String.join("、", fullParts)));
        cell.setSelected(active);
        if (!active) {
            if (current) ui.clickGlass(cell, LiquidGlass.Tier.CAPSULE_IDLE, 10, false, () -> select(date));
            else ui.click(cell, Color.TRANSPARENT, 10, 0, () -> select(date));
        } else {
            cell.setBackground(new LiquidGlass.GlassDrawable(ui, LiquidGlass.Tier.CAPSULE_ACTIVE, 10));
        }
    }

    private void editDay(LinearLayout body, Backup.Day day, Set<Training.Part> parts,
                         LocalDate today, LinearLayout activeCell, LinearLayout analysisCard) {
        LocalDate date = selected;
        LinearLayout card = ui.card();
        ui.heading(card, date.equals(today) ? "今天 · " + DAY.format(date) : DAY.format(date));
        card.addView(ui.text("体重（kg）", 14, weightColor, true));
        ui.gap(card, 4);
        EditText weight = ui.field("体重（kg，可留空）", day.weight() == null ? "" : Ui.weight(day.weight()),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, 16);
        weight.setImeOptions(EditorInfo.IME_ACTION_DONE);
        Runnable saveWeight = () -> {
            try {
                String text = weight.getText().toString().strip();
                Double value = text.isEmpty() ? null : Ui.decimal(text);
                Backup.Data latest = app.store.data();
                Backup.Day stored = latest.days().getOrDefault(date, EMPTY);
                Backup.Day replacement = new Backup.Day(value, stored.parts(), stored.manualParts());
                Backup.Data updated = latest.withDay(date, replacement);
                if (app.save(updated)) {
                    app.hideKeyboard();
                    renderCell(activeCell, date, today, replacement, latest.partsByDate().getOrDefault(date, Set.of()));
                    weightAnalysis.render(analysisCard, updated);
                    app.toast("体重已保存");
                }
            } catch (IllegalArgumentException invalid) {
                weight.setError("请输入 1–700 kg 的有效体重");
            }
        };
        weight.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            saveWeight.run();
            return true;
        });
        LinearLayout weightRow = ui.row();
        weightRow.addView(weight, new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(weightRow, 8);
        weightRow.addView(ui.button("保存体重", false, saveWeight));
        card.addView(weightRow);
        ui.gap(card, 12);
        LinearLayout partControls = ui.column();
        card.addView(partControls);
        renderParts(partControls, date, today, activeCell, day, parts);
        ui.addCard(body, card);
    }

    private void renderParts(LinearLayout controls, LocalDate date, LocalDate today, LinearLayout activeCell,
                             Backup.Day day, Set<Training.Part> parts) {
        controls.removeAllViews();
        TextView status = ui.text(day.manualParts() ? "训练部位 · 手动" : "训练部位", 14, partColor, true);
        controls.addView(status);
        ui.gap(controls, 2);
        LinearLayout row = null;
        int index = 0;
        for (Training.Part part : Training.Part.values()) {
            if (part == Training.Part.ARMS && !parts.contains(part)) continue;
            if (index % 3 == 0 || part == Training.Part.ARMS) {
                row = ui.row();
                controls.addView(row);
            }
            index++;
            CheckBox check = new CheckBox(app);
            check.setText(part.label);
            check.setTextColor(partColor);
            check.setChecked(parts.contains(part));
            check.setMinimumHeight(ui.dp(44));
            check.setOnClickListener(view -> {
                EnumSet<Training.Part> manual = EnumSet.noneOf(Training.Part.class);
                manual.addAll(parts);
                if (check.isChecked()) manual.add(part);
                else manual.remove(part);
                if (!saveParts(controls, date, today, activeCell, manual, true)) check.setChecked(parts.contains(part));
            });
            row.addView(check, new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (day.manualParts()) {
            ui.gap(controls, 6);
            controls.addView(ui.chip("恢复自动", false,
                    () -> saveParts(controls, date, today, activeCell, Set.of(), false)));
        }
    }

    private boolean saveParts(LinearLayout controls, LocalDate date, LocalDate today, LinearLayout activeCell,
                              Set<Training.Part> parts, boolean override) {
        Backup.Data latest = app.store.data();
        Backup.Day day = new Backup.Day(latest.days().getOrDefault(date, EMPTY).weight(), parts, override);
        Backup.Data replacement = latest.withDay(date, day);
        if (!app.save(replacement)) return false;
        Set<Training.Part> effective = override ? parts : replacement.partsByDate().getOrDefault(date, Set.of());
        renderCell(activeCell, date, today, day, effective);
        renderParts(controls, date, today, activeCell, day, effective);
        return true;
    }

    private void sessions(LinearLayout body, Backup.Data data) {
        var sessions = new ArrayList<>(data.sessions());
        sessions.removeIf(session -> !session.date().equals(selected));
        sessions.sort(java.util.Comparator.comparingLong(Training.Session::savedAt).reversed());
        if (!sessions.isEmpty()) ui.heading(body, "当天训练");
        for (Training.Session session : sessions) {
            LinearLayout row = ui.card();
            ArrayList<String> names = new ArrayList<>();
            for (Training.ExerciseLog log : session.exercises()) names.add(log.exercise().label);
            LinearLayout header = ui.row();
            LinearLayout info = ui.column();
            info.addView(ui.text(String.join("、", names), 16, ui.ink, true));
            if (session.start() != null) ui.note(info, TrainingPage.timeRange(session));
            ui.note(info, session.exercises().size() + " 个动作 · " + session.setCount() + " 个正式组");
            header.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            header.addView(new Ui.Glyph(app, "chevron", ui.muted), new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
            row.addView(header);
            ui.clickGlass(row, LiquidGlass.Tier.CARD, 20, true, () -> {
                app.resetSecondaryScroll("session/" + session.id());
                app.training.session(session, app.returnTo(LegacyActivity.Tab.CALENDAR, "calendar", this::show));
            });
            ui.addCard(body, row);
        }
    }

    private final class MonthGrid extends LinearLayout {
        private final int slop = ViewConfiguration.get(app).getScaledTouchSlop();
        private float x;
        private float y;
        private boolean horizontal;
        private boolean vertical;

        MonthGrid() {
            super(app);
            TabPager.reserveHorizontal(this);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = event.getX();
                    y = event.getY();
                    horizontal = false;
                    vertical = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    return detect(event);
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    detect(event);
                    break;
                case MotionEvent.ACTION_UP:
                    float delta = event.getX() - x;
                    if (horizontal && Math.abs(delta) >= ui.dp(45)) changeMonth(delta < 0 ? 1 : -1);
                    else if (!horizontal && !vertical) performClick();
                    break;
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN:
                    horizontal = false;
                    vertical = true;
                    break;
            }
            return true;
        }

        @Override public boolean performClick() {
            return super.performClick();
        }

        private boolean detect(MotionEvent event) {
            if (vertical) return false;
            float dx = Math.abs(event.getX() - x);
            float dy = Math.abs(event.getY() - y);
            if (dy > slop && dy >= dx) vertical = true;
            if (!vertical && dx > slop && dx > 1.35f * dy) {
                horizontal = true;
                requestDisallowInterceptTouchEvent(true);
            }
            return horizontal;
        }
    }
}
