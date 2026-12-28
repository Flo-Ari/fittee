package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.View;
import android.widget.HorizontalScrollView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;

@SuppressLint("ViewConstructor") // Training history is supplied when the chart is created in code.
final class TrendView extends View {
    private static final int[] LIGHT_COLORS = {0xff294436, 0xff265a91, 0xff8d3f60, 0xff884b10, 0xff5352a0, 0xff167475};
    private static final int[] DARK_COLORS = {0xffa8d7ac, 0xff9fc5fc, 0xfff5a9c8, 0xfff8bb83, 0xffc4b8ff, 0xff85d6d2};
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M/d");

    record Point(int position, double measure) {}
    record Series(String label, int color, List<Point> points) {}
    record Chart(String label, List<LocalDate> dates, List<Series> series) {}
    private record Incline(double grade, double speed) {}

    private final Chart chart;
    private final Ui ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final DashPathEffect dashes;
    private final double min;
    private final double range;

    TrendView(Context context, Ui ui, Chart chart) {
        super(context);
        this.ui = ui;
        this.chart = chart;
        dashes = new DashPathEffect(new float[]{ui.dp(5), ui.dp(4)}, 0);
        double low = chart.series().stream().flatMap(series -> series.points().stream())
                .mapToDouble(Point::measure).min().orElse(0);
        double high = chart.series().stream().flatMap(series -> series.points().stream())
                .mapToDouble(Point::measure).max().orElse(0);
        range = high == low ? Math.max(2, high * .2) : high - low;
        min = high == low ? Math.max(0, low - range / 2) : low;
        TabPager.reserveHorizontal(this);
        setContentDescription(chart.label() + "，" + chart.series().size() + " 条曲线，" + chart.dates().size()
                + " 次训练。可横向滚动查看，逐组数值见历史记录。");
    }

    static List<Chart> charts(Training.Exercise exercise, List<Training.History> history, boolean dark) {
        if (history.isEmpty()) return List.of();
        int[] colors = dark ? DARK_COLORS : LIGHT_COLORS;
        return switch (exercise.kind) {
            case WEIGHT -> List.of(single("最重正式组（kg）", history, colors[0],
                    point -> point.heaviest() == null ? null : point.heaviest().kg()));
            case BODYWEIGHT -> List.of(
                    single("无负重 · 单组最多次数（次）", history, colors[0],
                            point -> point.unweighted() == null ? null : (double) point.unweighted().reps()),
                    single("有负重 · 最重外加重量（kg）", history, colors[0],
                            point -> point.heaviest() == null ? null : point.heaviest().kg()));
            case HOLD -> List.of(single("单组最长时间（秒）", history, colors[0], point -> longest(point)));
            case ELLIPTICAL -> List.of(single("单组最长时间（分钟）", history, colors[0], point -> longest(point) / 60d));
            case INCLINE -> List.of(inclineChart(history, colors));
        };
    }

    private static double longest(Training.History point) {
        return point.log().sets().stream().mapToInt(set -> ((Training.TimedSet) set).seconds()).max().orElseThrow();
    }

    private static Chart single(String title, List<Training.History> history, int color,
                                Function<Training.History, Double> measure) {
        List<Point> points = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        for (Training.History item : history) {
            Double value = measure.apply(item);
            if (value == null) continue;
            points.add(new Point(dates.size(), value));
            dates.add(item.session().date());
        }
        return new Chart(title, dates, points.isEmpty() ? List.of() : List.of(new Series(title, color, points)));
    }

    private static Chart inclineChart(List<Training.History> history, int[] colors) {
        var points = new LinkedHashMap<Incline, List<Point>>();
        List<LocalDate> dates = new ArrayList<>();
        for (Training.History item : history) {
            var longest = new LinkedHashMap<Incline, Integer>();
            for (Training.SetRecord row : item.log().sets()) {
                Training.InclineSet set = (Training.InclineSet) row;
                longest.merge(new Incline(set.grade(), set.speed()), set.duration().seconds(), Math::max);
            }
            for (var entry : longest.entrySet()) {
                points.computeIfAbsent(entry.getKey(), key -> new ArrayList<>())
                        .add(new Point(dates.size(), entry.getValue() / 60d));
            }
            dates.add(item.session().date());
        }
        List<Series> lines = new ArrayList<>();
        for (var entry : points.entrySet()) {
            Incline profile = entry.getKey();
            lines.add(new Series(Ui.weight(profile.grade()) + "% · " + Ui.weight(profile.speed()) + " km/h",
                    colors[lines.size() % colors.length], entry.getValue()));
        }
        return new Chart("爬坡时间（分钟）", dates, lines);
    }

    int minimumWidth() {
        return ui.dp(70 + 31 * (chart.dates().size() - 1));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (chart.series().isEmpty()) return;
        // Display lists can be recorded while this chart is below the vertical viewport.
        // Only the horizontal chart viewport should affect the chart's drawing commands.
        int visibleLeft = 0;
        int visibleRight = getWidth();
        if (getParent() instanceof HorizontalScrollView window) {
            visibleLeft = window.getScrollX();
            visibleRight = visibleLeft + window.getWidth();
        }
        float top = ui.dp(13);
        float bottom = getHeight() - ui.dp(30);
        if (bottom <= top) return;
        paint.setTextSize(ui.dp(11));
        String high = Ui.number(min + range);
        String low = Ui.number(min);
        float axisWidth = Math.max(paint.measureText(high), paint.measureText(low)) + ui.dp(13);
        float start = axisWidth + ui.dp(8);
        float end = getWidth() - ui.dp(13);
        if (end <= start) return;
        int slots = chart.dates().size();
        float step = (end - start) / Math.max(1, slots - 1);
        paint.setColor(ui.line);
        paint.setStrokeWidth(ui.dp(1));
        canvas.drawLine(start, top, end, top, paint);
        canvas.drawLine(start, bottom, end, bottom, paint);
        int line = 0;
        for (Series series : chart.series()) {
            paint.setColor(series.color());
            paint.setStrokeWidth(ui.dp(2));
            paint.setPathEffect((line / LIGHT_COLORS.length) % 2 == 1 ? dashes : null);
            float priorX = 0;
            float priorY = 0;
            boolean prior = false;
            for (Point point : series.points()) {
                float x = slots == 1 ? (start + end) / 2 : start + step * point.position();
                float y = bottom - (float) ((point.measure() - min) / range) * (bottom - top);
                if (x >= visibleLeft - ui.dp(5)) {
                    if (prior) canvas.drawLine(priorX, priorY, x, y, paint);
                    canvas.drawCircle(x, y, ui.dp(3), paint);
                }
                if (x > visibleRight + ui.dp(5)) break;
                priorX = x;
                priorY = y;
                prior = true;
            }
            line++;
        }
        paint.setPathEffect(null);
        paint.setColor(ui.muted);
        int interval = step >= ui.dp(52) ? 1 : 2;
        for (int i = 0; i < slots; i++) {
            if (i % interval != 0 && i != slots - 1) continue;
            if (interval > 1 && i == slots - 2 && i > 0) continue;
            float x = slots == 1 ? (start + end) / 2 : start + i * step;
            if (x < visibleLeft || x > visibleRight) continue;
            String day = DATE.format(chart.dates().get(i));
            canvas.drawText(day, Math.min(getWidth() - paint.measureText(day), x - paint.measureText(day) / 2),
                    getHeight() - ui.dp(8), paint);
        }
        // Draw the scale at the viewport edge so reaching older points retains the units and range.
        paint.setColor(ui.surface);
        canvas.drawRect(visibleLeft, 0, visibleLeft + axisWidth - ui.dp(5), bottom + ui.dp(7), paint);
        paint.setColor(ui.muted);
        canvas.drawText(high, visibleLeft, top + ui.dp(4), paint);
        canvas.drawText(low, visibleLeft, bottom + ui.dp(4), paint);
    }
}
