package com.fittee.app;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.List;
import java.util.function.DoubleSupplier;

final class EnergyCalculator {
    static final String RESTING_LABEL = "基础代谢估算";
    private static final int INTEGER = InputType.TYPE_CLASS_NUMBER;
    private static final int DECIMAL = INTEGER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    private final LegacyActivity app;
    private final Ui ui;

    EnergyCalculator(LegacyActivity app, Ui ui) {
        this.app = app;
        this.ui = ui;
    }

    void resting(Runnable back) {
        app.screen("energy/resting", RESTING_LABEL, null, back, body -> {
            LinearLayout card = ui.card();
            ui.note(card, "Mifflin–St Jeor 静息能量消耗（REE），单位为 kcal/天。");
            ui.gap(card, 10);
            TextView result = result();
            card.addView(ui.text("公式参数", 14, ui.ink, true));
            var profiles = EnergyEstimate.Profile.values();
            RadioGroup profile = choices(List.of(profiles[0].label, profiles[1].label), result, false);
            card.addView(profile);
            EditText age = field(card, "年龄（岁）", "", INTEGER, result);
            EditText height = field(card, "身高（cm）", "", DECIMAL, result);
            EditText weight = weight(card, result);
            addCalculation(card, result, R.string.resting_estimate, () -> {
                int selected = selected(profile);
                if (selected == -1) throw new IllegalArgumentException("请选择公式参数");
                int years = (int) read(age, 19, 78, true);
                return EnergyEstimate.resting(read(weight, 1, 700, false), read(height, 50, 300, false),
                        years, profiles[selected]);
            });
            source(card, "查看原始研究", EnergyEstimate.RESTING_SOURCE);
            ui.addCard(body, card);
        });
    }

    void activity(EnergyEstimate.Activity activity, Runnable back) {
        app.screen("energy/" + activity.name(), activity.label, null, back, body -> {
            LinearLayout card = ui.card();
            ui.note(card, "该时段总消耗估算（含静息） · MET × 体重（kg）× 时长（小时）");
            ui.gap(card, 10);
            TextView result = result();
            card.addView(ui.text("活动强度", 14, ui.ink, true));
            List<String> labels = activity.intensities.stream().map(option ->
                    option.label() + " · " + Ui.number(option.met()) + " MET")
                    .collect(java.util.stream.Collectors.toList());
            RadioGroup intensity = choices(labels, result, true);
            card.addView(intensity);
            EditText weight = weight(card, result);
            EditText minutes = field(card, "时长（分钟）", "", DECIMAL, result);
            addCalculation(card, result, R.string.food_estimate, () -> EnergyEstimate.activity(
                    read(weight, 1, 700, false), read(minutes, .01, 1440, false),
                    activity.intensities.get(selected(intensity))));
            source(card, "查看 2024 成人活动系数", activity.source);
            ui.addCard(body, card);
        });
    }

    private RadioGroup choices(List<String> labels, TextView result, boolean selectFirst) {
        RadioGroup group = new RadioGroup(app);
        group.setOrientation(selectFirst ? RadioGroup.VERTICAL : RadioGroup.HORIZONTAL);
        for (String label : labels) {
            RadioButton choice = new RadioButton(app);
            choice.setId(View.generateViewId());
            choice.setText(label);
            choice.setTextColor(ui.ink);
            choice.setMinimumHeight(ui.dp(44));
            group.addView(choice);
        }
        if (selectFirst) group.check(group.getChildAt(0).getId());
        group.setOnCheckedChangeListener((ignored, id) -> result.setText(""));
        return group;
    }

    private static int selected(RadioGroup group) {
        return group.indexOfChild(group.findViewById(group.getCheckedRadioButtonId()));
    }

    private TextView result() {
        TextView result = ui.text("", 15, ui.muted, false);
        result.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return result;
    }

    private EditText weight(LinearLayout card, TextView result) {
        var latest = WeightHistory.latest(app.store.data());
        return field(card, "体重（kg）", latest == null ? "" : Ui.weight(latest.kg()), DECIMAL, result);
    }

    private EditText field(LinearLayout card, String label, String value, int type, TextView result) {
        ui.gap(card, 8);
        EditText field = ui.field("", value, type, 12);
        field.setId(View.generateViewId());
        field.setSaveEnabled(false);
        TextView caption = ui.text(label, 14, ui.ink, true);
        caption.setLabelFor(field.getId());
        card.addView(caption);
        card.addView(field);
        ui.watch(field, ignored -> result.setText(""));
        return field;
    }

    private static double read(EditText field, double min, double max, boolean integer) {
        try {
            String raw = field.getText().toString().strip();
            double value = integer ? Integer.parseInt(raw) : Ui.decimal(raw);
            if (value < min || value > max) throw new IllegalArgumentException();
            return value;
        } catch (IllegalArgumentException invalid) {
            field.setError("请输入 " + Ui.number(min) + "–" + Ui.number(max) + (integer ? " 的整数" : " 的数值"));
            field.requestFocus();
            throw new IllegalArgumentException();
        }
    }

    private void addCalculation(LinearLayout card, TextView result, int format, DoubleSupplier estimate) {
        ui.gap(card, 12);
        card.addView(ui.button("计算", true, () -> {
            try {
                double kcal = estimate.getAsDouble();
                app.hideKeyboard();
                String num = Ui.number(kcal);
                result.setText(ui.kcalSpan(app.getString(format, num), num, 2.25f));
            } catch (IllegalArgumentException invalid) {
                result.setText("");
                if (invalid.getMessage() != null) app.toast(invalid.getMessage());
            }
        }));
        ui.gap(card, 10);
        card.addView(result, new LinearLayout.LayoutParams(-1, -2));
    }

    private void source(LinearLayout card, String label, String url) {
        ui.gap(card, 8);
        card.addView(ui.chip(label, false, () -> {
            try {
                app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (ActivityNotFoundException missing) {
                app.alert(label, url);
            }
        }));
    }
}
