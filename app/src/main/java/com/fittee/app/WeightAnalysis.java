package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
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
    private int pageEnd = -1;

    WeightAnalysis(Context context, Ui ui, int weightColor) {
        this.context = context;
        this.ui = ui;
        this.weightColor = weightColor;
    }

    int pageEnd() {
        return pageEnd;
    }

    void restoreState(int end) {
        pageEnd = end;
    }

    void render(LinearLayout card, Backup.Data data) {
        card.removeAllViews();
        ui.heading(card, "体重分析");
        var entries = WeightHistory.entries(data);
        if (entries.isEmpty()) {
            ui.note(card, "记录体重后查看趋势。");
            return;
        }
        card.addView(new Chart(context, entries), new LinearLayout.LayoutParams(-1, ui.dp(164)));
        card.addView(ui.text("自然月增减", 15, ui.ink, true));
        ui.note(card, "（月末次 − 月首次）÷ 月首次 × 100%");
        LinearLayout months = ui.column();
        card.addView(months);
        var summaries = WeightHistory.months(entries);
        int resolvedEnd = pageEnd < 1 ? summaries.size() : Math.min(pageEnd, summaries.size());
        renderMonths(months, summaries, resolvedEnd);
    }

    private void renderMonths(LinearLayout target, List<WeightHistory.Month> months, int end) {
        pageEnd = end == months.size() ? -1 : end;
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
        private final PointF plotted = new PointF();
        private final PointF extreme = new PointF();
        private final WeightHistory.Highlights highlights;
        private final double min;
        private final double max;

        Chart(Context context, List<WeightHistory.Entry> entries) {
            super(context);
            this.entries = entries;
            highlights = WeightHistory.highlights(entries);
            double lowest = entries.get(highlights.lowest()).kg();
            double highest = entries.get(highlights.highest()).kg();
            double padding = Math.max(.5, (highest - lowest) * .08);
            min = Math.max(0, lowest - padding);
            max = highest + padding;
            setContentDescription("体重折线图（kg），" + entries.size() + " 条记录，"
                    + entries.get(0).date() + " 至 " + entries.get(highlights.latest()).date()
                    + "，最高 " + value(highlights.highest()) + "，最低 " + value(highlights.lowest())
                    + "，最新 " + value(highlights.latest()));
        }

        private String value(int index) {
            return Ui.number(entries.get(index).kg());
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setTextSize(ui.dp(11));
            String low = Ui.number(min);
            String high = Ui.number(max);
            float left = Math.max(paint.measureText(low), paint.measureText(high)) + ui.dp(9);
            float right = getWidth() - ui.dp(5);
            if (right <= left) return;
            float top = ui.dp(29);
            float bottom = getHeight() - ui.dp(53);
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
            canvas.drawText("kg", 0, ui.dp(14), paint);
            String firstLabel = first.toString();
            float labelY = getHeight() - ui.dp(10);
            if (days == 0) {
                canvas.drawText(firstLabel, (left + right - paint.measureText(firstLabel)) / 2, labelY, paint);
            } else {
                String lastLabel = last.toString();
                float lastX = right - paint.measureText(lastLabel);
                if (left + paint.measureText(firstLabel) + ui.dp(4) <= lastX) {
                    canvas.drawText(firstLabel, left, labelY, paint);
                }
                canvas.drawText(lastLabel, Math.max(0, lastX), labelY, paint);
            }

            path.rewind();
            paint.setColor(weightColor);
            for (int index = 0; index < entries.size(); index++) {
                position(plotted, index, days, left, top, right, bottom);
                if (index == 0) path.moveTo(plotted.x, plotted.y);
                else path.lineTo(plotted.x, plotted.y);
                if (entries.size() <= 60) canvas.drawCircle(plotted.x, plotted.y, ui.dp(3), paint);
            }
            paint.setStrokeWidth(ui.dp(2));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(ui.dp(12));
            var metrics = paint.getFontMetrics();
            float height = metrics.descent - metrics.ascent + ui.dp(4);
            float gap = ui.dp(5);
            for (int index : highlights.points()) {
                position(plotted, index, days, left, top, right, bottom);
                float labelTop;
                float avoidX = Float.NaN;
                if (highlights.highest() != highlights.lowest() && index == highlights.highest()) {
                    labelTop = top - gap - height;
                } else if (highlights.highest() != highlights.lowest() && index == highlights.lowest()) {
                    labelTop = bottom + gap;
                } else {
                    // Keep the latest label inside the plot while the extremes own the outer rows.
                    float above = plotted.y - gap - height;
                    boolean abovePoint = above >= top;
                    labelTop = abovePoint ? above : plotted.y + gap;
                    if (highlights.highest() != highlights.lowest()) {
                        position(extreme, abovePoint ? highlights.highest() : highlights.lowest(),
                                days, left, top, right, bottom);
                        // A nearby extreme's leader can cross the latest label's row.
                        if (abovePoint ? extreme.y >= labelTop : extreme.y <= labelTop + height) {
                            avoidX = extreme.x;
                        }
                    }
                }
                drawLabel(canvas, plotted, labelTop, height, metrics.ascent, value(index), left, right, avoidX);
            }
        }

        private void position(PointF point, int index, long days, float left, float top, float right, float bottom) {
            var entry = entries.get(index);
            float x = days == 0 ? (left + right) / 2 : left
                    + (right - left) * (entry.date().toEpochDay() - entries.get(0).date().toEpochDay()) / days;
            float y = bottom - (float) ((entry.kg() - min) / (max - min)) * (bottom - top);
            point.set(x, y);
        }

        private void drawLabel(Canvas canvas, PointF point, float y, float height,
                               float ascent, String value, float left, float right, float avoidX) {
            float inset = ui.dp(4);
            float width = paint.measureText(value) + 2 * inset;
            if (width > right - left) return;
            float x = Math.max(left, Math.min(point.x - width / 2, right - width));
            float clearance = ui.dp(7);
            if (avoidX >= x - clearance && avoidX <= x + width + clearance) {
                float before = avoidX - clearance - width;
                float after = avoidX + clearance;
                if (before >= left && (after + width > right || x - before <= after - x)) x = before;
                else if (after + width <= right) x = after;
            }
            float anchor = Math.max(x + inset, Math.min(point.x, x + width - inset));
            paint.setColor(weightColor);
            paint.setStrokeWidth(ui.dp(1));
            canvas.drawLine(point.x, point.y, anchor, y > point.y ? y : y + height, paint);
            canvas.drawCircle(point.x, point.y, ui.dp(3), paint);
            paint.setColor(ui.surface);
            canvas.drawRoundRect(x, y, x + width, y + height, inset, inset, paint);
            paint.setColor(ui.ink);
            canvas.drawText(value, x + inset, y + ui.dp(2) - ascent, paint);
        }
    }
}
