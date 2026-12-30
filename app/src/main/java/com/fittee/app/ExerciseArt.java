package com.fittee.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.widget.ImageView;

@SuppressLint("ViewConstructor") // The exercise determines the drawable for this card.
final class ExerciseArt extends ImageView {
    ExerciseArt(Context context, Training.Exercise exercise, Ui ui) {
        super(context);
        setImageResource(switch (exercise) {
            case BENCH -> R.drawable.fitness_bench;
            case INCLINE_PRESS -> R.drawable.fitness_incline_press;
            case BARBELL_BENCH -> R.drawable.fitness_barbell_bench;
            case BARBELL_INCLINE -> R.drawable.fitness_barbell_incline;
            case LAT_WIDE -> R.drawable.fitness_lat_wide;
            case LAT_OVERHAND -> R.drawable.fitness_lat_overhand;
            case LAT_UNDERHAND -> R.drawable.fitness_lat_underhand;
            case SEATED_ROW -> R.drawable.fitness_seated_row;
            case BARBELL_ROW -> R.drawable.fitness_barbell_row;
            case SQUAT -> R.drawable.fitness_squat;
            case SMITH_SQUAT -> R.drawable.fitness_smith_squat;
            case SPLIT_SQUAT -> R.drawable.fitness_split_squat;
            case LEG_PRESS -> R.drawable.fitness_leg_press;
            case RDL -> R.drawable.fitness_rdl;
            case HIP_THRUST -> R.drawable.fitness_hip_thrust;
            case HIP_ABDUCTION -> R.drawable.fitness_hip_abduction;
            case HIP_ADDUCTION -> R.drawable.fitness_hip_adduction;
            case SEATED_DUMBBELL_PRESS -> R.drawable.fitness_seated_dumbbell_press;
            case DUMBBELL_PRESS -> R.drawable.fitness_dumbbell_press;
            case BARBELL_PRESS -> R.drawable.fitness_barbell_press;
            case SEATED_BARBELL_PRESS -> R.drawable.fitness_seated_barbell_press;
            case LATERAL_RAISE -> R.drawable.fitness_lateral_raise;
            case FACE_PULL -> R.drawable.fitness_face_pull;
            case REVERSE_FLY -> R.drawable.fitness_reverse_fly;
            case CURL -> R.drawable.fitness_curl;
            case PUSHDOWN -> R.drawable.fitness_pushdown;
            case PEC_DECK -> R.drawable.fitness_pec_deck;
            case LOW_CHEST_FLY -> R.drawable.fitness_low_chest_fly;
            case PUSHUP -> R.drawable.fitness_pushup;
            case PULLUP_WIDE -> R.drawable.fitness_pullup_wide;
            case PULLUP_NARROW -> R.drawable.fitness_pullup_narrow;
            case PULLUP_OVERHAND -> R.drawable.fitness_pullup_overhand;
            case PULLUP_NEUTRAL -> R.drawable.fitness_pullup_neutral;
            case PULLUP_UNDERHAND -> R.drawable.fitness_pullup_underhand;
            case DIPS -> R.drawable.fitness_dips;
            case EXTENSION -> R.drawable.fitness_extension;
            case HANG -> R.drawable.fitness_hang;
            case PLANK -> R.drawable.fitness_plank;
            case ELLIPTICAL -> R.drawable.fitness_elliptical;
            case INCLINE_WALK -> R.drawable.fitness_incline_walk;
            case LAT_PULLDOWN -> R.drawable.fitness_lat_pulldown;
            case PULLUP -> R.drawable.fitness_pullup;
            case SHOULDER_PRESS -> R.drawable.fitness_shoulder_press;
        });
        setColorFilter(ui.ink);
        setScaleType(ScaleType.FIT_CENTER);
        ui.pad(this, 0, 15);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
}
