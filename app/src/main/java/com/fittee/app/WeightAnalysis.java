package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class WeightAnalysis {
    private static final int PAGE_SIZE = 6;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuu年M月", Locale.CHINA);
    private final Ui ui;
    private final Context context;
    private final int weightColor;

    WeightAnalysis(Context context, Ui ui, int weightColor) {
        this.context = context;
        this.ui = ui;
        this.weightColor = weightColor;
    }

    void render(LinearLayout card, Backup.Data data) {
        card.removeAllViews();
        ui.heading(card, "体重分析");
        var entries = WeightHistory.entries(data);
        if (entries.isEmpty()) {
            ui.note(card, "记录体重后查看趋势。");
            return;
        }
        var latest = entries.get(entries.size() - 1);
        ui.note(card, "最近记录 · " + latest.date() + " · " + Ui.number(latest.kg()) + " kg");
        card.addView(new Chart(context, entries), new LinearLayout.LayoutParams(-1, ui.dp(164)));
        card.addView(ui.text("自然月增减", 15, ui.ink, true));
        ui.note(card, "（月末次 − 月首次）÷ 月首次 × 100%");
        LinearLayout months = ui.column();
        card.addView(months);
        var summaries = WeightHistory.months(entries);
        renderMonths(months, summaries, summaries.size());
    }

    private void renderMonths(LinearLayout target, List<WeightHistory.Month> months, int end) {
        target.removeAllViews();
        int start = Math.max(0, end - PAGE_SIZE);
        for (int index = end - 1; index >= start; index--) {
            var month = months.get(index);
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(31));
            row.addView(ui.text(MONTH.format(month.month()), 14, ui.ink, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            Double percent = month.percent();
            String label = "数据不足";
            int color = ui.muted;
            if (percent != null) {
                String magnitude = Math.abs(percent) < .01 ? "<0.01%" : Ui.number(Math.abs(percent)) + "%";
                label = percent > 0 ? "上升 " + magnitude : percent < 0 ? "下降 " + magnitude : "持平 0%";
                color = percent > 0 ? ui.rust : percent < 0 ? ui.accent : ui.muted;
            }
            TextView change = ui.text(label, 14, color, true);
            change.setGravity(Gravity.END);
            row.addView(change);
            target.addView(row);
        }
        if (start > 0 || end < months.size()) {
            LinearLayout navigation = ui.row();
            if (start > 0) navigation.addView(ui.chip("更早月份", false, () -> renderMonths(target, months, start)));
            if (end < months.size()) {
                if (start > 0) ui.gap(navigation, 6);
                navigation.addView(ui.chip("较新月份", false,
                        () -> renderMonths(target, months, Math.min(months.size(), end + PAGE_SIZE))));
            }
            target.addView(navigation);
        }
    }

    @SuppressLint("ViewConstructor")
    private final class Chart extends View {
        private final List<WeightHistory.Entry> entries;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final double min;
        private final double max;

        Chart(Context context, List<WeightHistory.Entry> entries) {
            super(context);
            this.entries = entries;
            var statistics = entries.stream().mapToDouble(WeightHistory.Entry::kg).summaryStatistics();
            double padding = Math.max(.5, (statistics.getMax() - statistics.getMin()) * .08);
            min = Math.max(0, statistics.getMin() - padding);
            max = statistics.getMax() + padding;
            setContentDescription("体重折线图（kg），" + entries.size() + " 条记录，"
                    + entries.get(0).date() + " 至 " + entries.get(entries.size() - 1).date());
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setTextSize(ui.dp(11));
            String low = Ui.number(min);
            String high = Ui.number(max);
            float left = Math.max(paint.measureText(low), paint.measureText(high)) + ui.dp(9);
            float right = getWidth() - ui.dp(4);
            if (right <= left) return;
            float top = ui.dp(17);
            float bottom = getHeight() - ui.dp(28);
            paint.setColor(ui.line);
            paint.setStrokeWidth(ui.dp(1));
            canvas.drawLine(left, top, right, top, paint);
            canvas.drawLine(left, bottom, right, bottom, paint);

            var first = entries.get(0).date();
            var last = entries.get(entries.size() - 1).date();
            long days = last.toEpochDay() - first.toEpochDay();
            paint.setColor(ui.muted);
            canvas.drawText(high, 0, top + ui.dp(4), paint);
            canvas.drawText(low, 0, bottom + ui.dp(4), paint);
            String firstLabel = first.toString();
            float labelY = bottom + ui.dp(17);
            if (days == 0) {
                canvas.drawText(firstLabel, (left + right - paint.measureText(firstLabel)) / 2, labelY, paint);
            } else {
                String lastLabel = last.toString();
                canvas.drawText(firstLabel, left, labelY, paint);
                canvas.drawText(lastLabel, Math.max(left + paint.measureText(firstLabel) + ui.dp(4),
                        right - paint.measureText(lastLabel)), labelY, paint);
            }

            path.rewind();
            paint.setColor(weightColor);
            for (int index = 0; index < entries.size(); index++) {
                var entry = entries.get(index);
                float x = days == 0 ? (left + right) / 2 : left
                        + (right - left) * (entry.date().toEpochDay() - first.toEpochDay()) / days;
                float y = bottom - (float) ((entry.kg() - min) / (max - min)) * (bottom - top);
                if (index == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
                if (entries.size() <= 60 || index == entries.size() - 1) canvas.drawCircle(x, y, ui.dp(3), paint);
            }
            paint.setStrokeWidth(ui.dp(2));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
