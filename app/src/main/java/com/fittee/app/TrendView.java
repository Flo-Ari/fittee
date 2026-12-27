package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@SuppressLint("ViewConstructor") // Training history is supplied when the chart is created in code.
final class TrendView extends View {
    record Value(String date, double measure) {}

    private final List<Value> values;
    private final Ui ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    TrendView(Context context, Ui ui, List<Training.History> history, boolean unweighted, String label) {
        super(context);
        this.ui = ui;
        DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("M/d");
        ArrayList<Value> points = new ArrayList<>();
        for (Training.History point : history) {
            Training.WorkSet set = unweighted ? point.unweighted() : point.heaviest();
            if (set != null) points.add(new Value(dateFormat.format(point.session().date()), unweighted ? set.reps() : set.kg()));
        }
        values = points.subList(Math.max(0, points.size() - 12), points.size());
        setContentDescription(label + "，" + values.size() + " 个记录点，数值见下方历史");
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    boolean empty() {
        return values.isEmpty();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (values.isEmpty()) return;
        double min = values.stream().mapToDouble(Value::measure).min().orElse(0);
        double max = values.stream().mapToDouble(Value::measure).max().orElse(0);
        double range = max - min;
        if (range == 0) {
            range = Math.max(2, max * .2);
            min = Math.max(0, min - range / 2);
        }
        float top = ui.dp(13);
        float bottom = getHeight() - ui.dp(25);
        if (bottom <= top) return;
        paint.setTextSize(ui.dp(11));
        String highLabel = Ui.number(min + range);
        String lowLabel = Ui.number(min);
        float left = Math.max(paint.measureText(highLabel), paint.measureText(lowLabel)) + ui.dp(12);
        float right = getWidth() - ui.dp(12);
        paint.setColor(Ui.LINE);
        paint.setStrokeWidth(ui.dp(1));
        canvas.drawLine(left, top, right, top, paint);
        canvas.drawLine(left, bottom, right, bottom, paint);
        paint.setColor(Ui.MUTED);
        canvas.drawText(highLabel, 0, top + ui.dp(4), paint);
        canvas.drawText(lowLabel, 0, bottom + ui.dp(4), paint);
        float priorX = 0;
        float priorY = 0;
        for (int i = 0; i < values.size(); i++) {
            float x = values.size() == 1 ? (left + right) / 2 : left + (right - left) * i / (values.size() - 1);
            Value value = values.get(i);
            float y = bottom - (float) ((value.measure() - min) / range) * (bottom - top);
            paint.setStrokeWidth(ui.dp(2));
            paint.setColor(Ui.FOREST);
            if (i > 0) canvas.drawLine(priorX, priorY, x, y, paint);
            canvas.drawCircle(x, y, ui.dp(4), paint);
            priorX = x;
            priorY = y;
        }
        paint.setColor(Ui.MUTED);
        String first = values.get(0).date();
        if (values.size() == 1) {
            canvas.drawText(first, (left + right - paint.measureText(first)) / 2, getHeight() - ui.dp(5), paint);
        } else {
            String last = values.get(values.size() - 1).date();
            canvas.drawText(first, left, getHeight() - ui.dp(5), paint);
            canvas.drawText(last, right - paint.measureText(last), getHeight() - ui.dp(5), paint);
        }
    }
}
