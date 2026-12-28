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
    private final int outline;
    private final int equipmentColor;
    private final Picture drawing = new Picture();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);

    ExerciseArt(Context context, Training.Exercise exercise, boolean dark) {
        super(context);
        outline = dark ? 0xffc0d7bd : 0xff344d3a;
        equipmentColor = dark ? 0xff91a789 : 0xff81967b;
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        drawArt(drawing.beginRecording(108, 74), exercise, dark ? 0xff364d3d : 0xffd7e3ca);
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

    private void drawArt(Canvas canvas, Training.Exercise exercise, int backdrop) {
        fill(canvas, 54, 36, 32, backdrop);
        equipment(canvas, 16, 62, 92, 62);
        switch (exercise) {
            case BENCH, BARBELL_BENCH -> {
                equipment(canvas, 25, 48, 72, 48, 72, 62);
                equipment(canvas, 31, 48, 31, 62);
                pose(canvas, 28, 38, new float[]{38, 43, 61, 45, 73, 51, 79, 61}, new float[]{40, 44, 47, 34, 47, 21});
                if (exercise == Training.Exercise.BENCH) bar(canvas, 41, 53, 20);
                else bar(canvas, 29, 67, 20);
            }
            case INCLINE_PRESS, BARBELL_INCLINE -> {
                equipment(canvas, 35, 31, 61, 51, 77, 51, 77, 62);
                equipment(canvas, 52, 46, 46, 62);
                pose(canvas, 35, 22, new float[]{42, 32, 60, 48, 72, 52, 79, 62}, new float[]{43, 32, 53, 29, 57, 15});
                if (exercise == Training.Exercise.INCLINE_PRESS) bar(canvas, 51, 63, 15);
                else bar(canvas, 37, 72, 15);
            }
            case LAT_WIDE -> rearPull(canvas, true, 25, false, false);
            case LAT_OVERHAND -> rearPull(canvas, true, 17, false, false);
            case LAT_UNDERHAND -> rearPull(canvas, true, 12, true, false);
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
            case SQUAT, SMITH_SQUAT -> {
                if (exercise == Training.Exercise.SMITH_SQUAT) {
                    equipment(canvas, 25, 62, 25, 10, 75, 10, 75, 62);
                    equipment(canvas, 30, 62, 30, 15, 70, 15, 70, 62);
                }
                pose(canvas, 48, 23, new float[]{47, 34, 40, 46, 62, 47, 56, 61, 64, 61}, new float[]{47, 34, 60, 39, 62, 31});
                bar(canvas, 29, 68, 32);
            }
            case SPLIT_SQUAT -> {
                equipment(canvas, 22, 47, 37, 47, 35, 62);
                pose(canvas, 55, 21, new float[]{54, 31, 51, 43, 67, 49, 64, 61, 74, 61},
                        new float[]{54, 31, 56, 42, 59, 49});
                body(canvas, 51, 43, 46, 55, 31, 47);
                bar(canvas, 55, 63, 49);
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
            case HIP_ABDUCTION, HIP_ADDUCTION -> {
                equipment(canvas, 35, 43, 73, 43, 73, 51, 35, 51, 35, 43);
                equipment(canvas, 43, 51, 43, 62, 65, 62, 65, 51);
                int spread = exercise == Training.Exercise.HIP_ABDUCTION ? 23 : 9;
                pose(canvas, 54, 21, new float[]{54, 30, 54, 41, 54 - spread, 54, 51 - spread, 61},
                        new float[]{54, 41, 54 + spread, 54, 57 + spread, 61});
                body(canvas, 45, 41, 45, 32, 63, 32, 63, 41);
                equipment(canvas, 54 - spread, 49, 54 - spread, 54);
                equipment(canvas, 54 + spread, 49, 54 + spread, 54);
            }
            case SHOULDER_PRESS, SEATED_DUMBBELL_PRESS, DUMBBELL_PRESS, BARBELL_PRESS, SEATED_BARBELL_PRESS -> {
                boolean seated = exercise == Training.Exercise.SEATED_DUMBBELL_PRESS
                        || exercise == Training.Exercise.SEATED_BARBELL_PRESS;
                boolean dumbbell = exercise == Training.Exercise.SEATED_DUMBBELL_PRESS
                        || exercise == Training.Exercise.DUMBBELL_PRESS;
                if (seated) equipment(canvas, 39, 44, 69, 44, 69, 62, 39, 62, 39, 44);
                pose(canvas, 53, 21, new float[]{53, 31, 53, 46, 44, 61, 39, 61}, new float[]{53, 46, 62, 61, 67, 61});
                body(canvas, 53, 31, 41, 30, 38, 14);
                body(canvas, 53, 31, 65, 30, 69, 14);
                if (dumbbell) {
                    bar(canvas, 32, 44, 13);
                    bar(canvas, 63, 75, 13);
                } else bar(canvas, 31, 76, 13);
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
                pose(canvas, 45, 22, new float[]{45, 31, 43, 46, 45, 61, 54, 61}, new float[]{45, 32, 54, 39, 62, 45});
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
            case PULLUP_WIDE -> rearPull(canvas, false, 24, false, false);
            case PULLUP_NARROW -> rearPull(canvas, false, 8, false, false);
            case PULLUP_OVERHAND -> rearPull(canvas, false, 16, false, false);
            case PULLUP_NEUTRAL -> rearPull(canvas, false, 11, false, true);
            case PULLUP_UNDERHAND -> rearPull(canvas, false, 13, true, false);
            case HANG -> {
                equipment(canvas, 24, 62, 24, 9, 84, 9, 84, 62);
                pose(canvas, 57, 24, new float[]{55, 34, 55, 47, 51, 62},
                        new float[]{55, 33, 61, 24, 62, 10});
                body(canvas, 55, 34, 47, 42, 43, 35);
                body(canvas, 55, 47, 61, 56, 62, 62);
            }
            case PLANK -> pose(canvas, 77, 34, new float[]{66, 41, 47, 45, 25, 55, 20, 62},
                    new float[]{66, 41, 64, 60, 80, 60});
            case BARBELL_ROW -> {
                pose(canvas, 69, 27, new float[]{61, 35, 41, 40, 49, 49, 48, 60, 56, 60},
                        new float[]{61, 35, 51, 41, 58, 47});
                bar(canvas, 49, 69, 47);
            }
            case EXTENSION -> {
                equipment(canvas, 28, 56, 42, 53, 52, 40, 63, 41, 60, 62, 41, 62);
                pose(canvas, 77, 21, new float[]{69, 29, 54, 40, 40, 51, 29, 56},
                        new float[]{69, 29, 68, 40, 63, 32});
            }
            case FACE_PULL -> {
                equipment(canvas, 85, 62, 85, 22, 74, 22, 58, 28);
                pose(canvas, 47, 22, new float[]{47, 31, 45, 47, 43, 61, 51, 61},
                        new float[]{47, 32, 59, 36, 57, 26});
                body(canvas, 47, 32, 37, 33, 43, 23);
            }
            case PEC_DECK -> {
                equipment(canvas, 28, 61, 28, 32, 36, 22, 72, 22, 80, 32, 80, 61);
                equipment(canvas, 44, 47, 64, 47, 64, 61);
                pose(canvas, 54, 29, new float[]{54, 38, 54, 47, 49, 55, 47, 62},
                        new float[]{54, 47, 61, 55, 63, 62});
                body(canvas, 54, 38, 39, 43, 38, 33);
                body(canvas, 54, 38, 69, 43, 70, 33);
            }
            case REVERSE_FLY -> {
                pose(canvas, 64, 29, new float[]{57, 36, 43, 43, 52, 49, 48, 61, 55, 61},
                        new float[]{57, 36, 46, 29, 32, 26});
                body(canvas, 57, 36, 70, 42, 82, 37);
                bar(canvas, 25, 36, 25);
                bar(canvas, 78, 89, 36);
            }
            case DIPS -> {
                equipment(canvas, 30, 62, 30, 42, 65, 42, 65, 62);
                equipment(canvas, 51, 62, 51, 45, 83, 45, 83, 62);
                pose(canvas, 57, 22, new float[]{53, 31, 51, 47, 60, 54, 57, 60},
                        new float[]{53, 31, 43, 34, 43, 42});
                body(canvas, 53, 31, 62, 37, 65, 45);
            }
            case LOW_CHEST_FLY -> {
                equipment(canvas, 25, 62, 25, 14, 83, 14, 83, 62);
                equipment(canvas, 25, 21, 42, 37);
                equipment(canvas, 83, 21, 67, 37);
                pose(canvas, 54, 25, new float[]{54, 34, 53, 46, 46, 61, 42, 61},
                        new float[]{53, 46, 63, 60, 69, 60});
                body(canvas, 54, 34, 42, 37, 53, 45, 67, 37, 54, 34);
            }
            case ELLIPTICAL -> {
                equipment(canvas, 25, 62, 35, 53, 66, 62, 81, 51, 76, 29);
                equipment(canvas, 35, 55, 50, 56, 63, 53, 74, 54);
                pose(canvas, 59, 19, new float[]{56, 28, 51, 41, 60, 46, 65, 53},
                        new float[]{56, 28, 64, 35, 75, 29});
                body(canvas, 51, 41, 48, 48, 40, 55);
            }
            case INCLINE_WALK -> {
                equipment(canvas, 23, 61, 79, 46, 84, 60, 23, 61);
                equipment(canvas, 79, 46, 86, 26, 71, 30);
                pose(canvas, 61, 18, new float[]{56, 27, 49, 39, 59, 42, 65, 50},
                        new float[]{56, 27, 60, 35, 71, 30});
                body(canvas, 49, 39, 41, 47, 32, 56);
            }
        }
    }

    private void rearPull(Canvas canvas, boolean seated, int grip, boolean underhand, boolean neutral) {
        int handY = seated ? 21 : 13;
        if (seated) {
            equipment(canvas, 20, 62, 20, 9, 88, 9, 88, 62);
            equipment(canvas, 54, 9, 54, handY);
            equipment(canvas, 42, 53, 66, 53, 66, 62);
        } else equipment(canvas, 24, 62, 24, 12, 84, 12, 84, 62);
        if (!neutral) bar(canvas, 50 - grip, 58 + grip, handY);
        else {
            equipment(canvas, 54 - grip, handY - 4, 54 - grip, handY + 4);
            equipment(canvas, 54 + grip, handY - 4, 54 + grip, handY + 4);
        }
        int shoulder = seated ? 35 : 31;
        fill(canvas, 54, shoulder - 10, 5, outline);
        body(canvas, 54, shoulder - 5, 54, shoulder, 44, shoulder + 1, 48, shoulder + 10,
                51, shoulder + 15, 57, shoulder + 15, 60, shoulder + 10, 64, shoulder + 1, 54, shoulder);
        equipment(canvas, 50, shoulder + 5, 54, shoulder + 10, 58, shoulder + 5);
        int elbow = Math.max(11, grip + 2);
        body(canvas, 44, shoulder + 1, 54 - elbow, shoulder - 3, 54 - grip, handY + (underhand ? 3 : 0));
        body(canvas, 64, shoulder + 1, 54 + elbow, shoulder - 3, 54 + grip, handY + (underhand ? 3 : 0));
        body(canvas, 51, shoulder + 15, 46, 57, 44, 62);
        body(canvas, 57, shoulder + 15, 62, 57, 64, 62);
    }

    private void pose(Canvas canvas, float headX, float headY, float[] torso, float[] arm) {
        fill(canvas, headX, headY, 4.6f, outline);
        body(canvas, torso);
        body(canvas, arm);
    }

    private void bar(Canvas canvas, float left, float right, float y) {
        equipment(canvas, left, y, right, y);
        body(canvas, left + 1, y - 3, left + 1, y + 3);
        body(canvas, right - 1, y - 3, right - 1, y + 3);
    }

    private void body(Canvas canvas, float... points) {
        stroke(canvas, outline, 3.2f, points);
    }

    private void equipment(Canvas canvas, float... points) {
        stroke(canvas, equipmentColor, 2f, points);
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
