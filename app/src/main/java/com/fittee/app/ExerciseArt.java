package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.view.View;

@SuppressLint("ViewConstructor") // Exercise illustrations are created in code with their exercise.
final class ExerciseArt extends View {
    private static final int OUTLINE = 0xff344d3a;
    private static final int EQUIPMENT = 0xff81967b;
    private final Picture drawing = new Picture();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

    ExerciseArt(Context context, Training.Exercise exercise) {
        super(context);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        drawArt(drawing.beginRecording(108, 74), exercise);
        drawing.endRecording();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        float scale = Math.min(getWidth() / 108f, getHeight() / 74f);
        canvas.save();
        canvas.translate((getWidth() - 108 * scale) / 2, (getHeight() - 74 * scale) / 2);
        canvas.scale(scale, scale);
        canvas.drawPicture(drawing);
        canvas.restore();
    }

    private void drawArt(Canvas canvas, Training.Exercise exercise) {
        fill(canvas, 54, 36, 32, 0xffd7e3ca);
        equipment(canvas, 16, 62, 92, 62);
        switch (exercise) {
            case BENCH -> {
                equipment(canvas, 25, 48, 72, 48, 72, 62);
                equipment(canvas, 31, 48, 31, 62);
                pose(canvas, 28, 38, new float[]{38, 43, 61, 45, 73, 51, 79, 61}, new float[]{40, 44, 47, 34, 47, 21});
                bar(canvas, 34, 61, 20);
            }
            case INCLINE_PRESS -> {
                equipment(canvas, 35, 31, 61, 51, 77, 51, 77, 62);
                equipment(canvas, 52, 46, 46, 62);
                pose(canvas, 35, 22, new float[]{42, 32, 60, 48, 72, 52, 79, 62}, new float[]{43, 32, 53, 29, 57, 15});
                bar(canvas, 48, 66, 15);
            }
            case LAT_PULLDOWN -> {
                equipment(canvas, 22, 60, 22, 10, 73, 10, 73, 26);
                equipment(canvas, 45, 50, 68, 50, 68, 61);
                pose(canvas, 53, 28, new float[]{54, 37, 56, 48, 70, 48, 74, 61}, new float[]{54, 36, 64, 40, 73, 29});
                bar(canvas, 63, 82, 27);
            }
            case SEATED_ROW -> {
                equipment(canvas, 83, 61, 83, 22, 88, 22, 88, 61);
                equipment(canvas, 28, 52, 47, 52, 47, 62);
                equipment(canvas, 63, 39, 85, 37);
                pose(canvas, 35, 26, new float[]{37, 36, 39, 50, 57, 51, 76, 56}, new float[]{38, 36, 51, 42, 62, 38});
            }
            case SQUAT -> {
                pose(canvas, 48, 23, new float[]{47, 34, 40, 46, 62, 47, 56, 61, 64, 61}, new float[]{47, 34, 60, 39, 62, 31});
                bar(canvas, 29, 68, 32);
            }
            case LEG_PRESS -> {
                equipment(canvas, 25, 45, 43, 59, 55, 59, 76, 34);
                equipment(canvas, 73, 23, 87, 36);
                pose(canvas, 28, 40, new float[]{35, 48, 46, 55, 59, 36, 77, 33}, new float[]{36, 48, 46, 49, 51, 54});
            }
            case RDL -> {
                pose(canvas, 66, 26, new float[]{59, 33, 42, 36, 47, 48, 44, 61, 52, 61}, new float[]{59, 34, 59, 44, 61, 55});
                bar(canvas, 52, 70, 55);
            }
            case HIP_THRUST -> {
                equipment(canvas, 23, 48, 46, 48, 46, 62);
                equipment(canvas, 28, 48, 28, 62);
                pose(canvas, 31, 39, new float[]{42, 44, 60, 43, 74, 42, 81, 61, 88, 61}, new float[]{43, 44, 51, 49, 61, 41});
                bar(canvas, 53, 67, 39);
            }
            case SHOULDER_PRESS -> {
                pose(canvas, 53, 21, new float[]{53, 31, 53, 46, 44, 61, 39, 61}, new float[]{53, 46, 62, 61, 67, 61});
                body(canvas, 53, 31, 41, 30, 38, 14);
                body(canvas, 53, 31, 65, 30, 69, 14);
                bar(canvas, 31, 76, 13);
            }
            case LATERAL_RAISE -> {
                pose(canvas, 53, 21, new float[]{53, 31, 53, 46, 48, 61, 43, 61}, new float[]{53, 46, 59, 61, 64, 61});
                body(canvas, 24, 31, 38, 32, 53, 31, 68, 32, 82, 31);
                bar(canvas, 19, 29, 31);
                bar(canvas, 77, 87, 31);
            }
            case CURL -> {
                pose(canvas, 49, 21, new float[]{48, 31, 47, 46, 46, 61, 53, 61}, new float[]{49, 32, 53, 42, 65, 32});
                bar(canvas, 57, 74, 31);
            }
            case PUSHDOWN -> {
                equipment(canvas, 83, 62, 83, 9, 62, 9, 62, 38);
                pose(canvas, 45, 22, new float[]{45, 31, 43, 46, 45, 61, 54, 61}, new float[]{45, 32, 50, 44, 62, 45});
                bar(canvas, 56, 66, 44);
            }
            case PUSHUP -> {
                pose(canvas, 77, 35, new float[]{67, 42, 49, 45, 34, 50, 23, 59, 21, 61}, new float[]{66, 42, 60, 51, 68, 61, 75, 61});
            }
            case PULLUP -> {
                equipment(canvas, 28, 61, 28, 11, 80, 11, 80, 61);
                pose(canvas, 53, 23, new float[]{53, 33, 53, 47, 61, 54, 56, 59}, new float[]{53, 33, 43, 31, 37, 24, 39, 12});
                body(canvas, 54, 33, 64, 31, 70, 24, 67, 12);
            }
        }
    }

    private void pose(Canvas canvas, float headX, float headY, float[] torso, float[] arm) {
        fill(canvas, headX, headY, 4.6f, OUTLINE);
        body(canvas, torso);
        body(canvas, arm);
    }

    private void bar(Canvas canvas, float left, float right, float y) {
        equipment(canvas, left, y, right, y);
        body(canvas, left + 1, y - 3, left + 1, y + 3);
        body(canvas, right - 1, y - 3, right - 1, y + 3);
    }

    private void body(Canvas canvas, float... points) {
        stroke(canvas, OUTLINE, 3.2f, points);
    }

    private void equipment(Canvas canvas, float... points) {
        stroke(canvas, EQUIPMENT, 2f, points);
    }

    private void fill(Canvas canvas, float x, float y, float radius, int color) {
        line.setColor(color);
        line.setStyle(Paint.Style.FILL);
        canvas.drawCircle(x, y, radius, line);
    }

    private void stroke(Canvas canvas, int color, float width, float[] points) {
        line.setColor(color);
        line.setStrokeWidth(width);
        line.setStyle(Paint.Style.STROKE);
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, line);
    }
}
