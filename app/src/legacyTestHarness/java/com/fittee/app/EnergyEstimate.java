package com.fittee.app;

import java.util.List;

final class EnergyEstimate {
    static final String RESTING_SOURCE = "https://pubmed.ncbi.nlm.nih.gov/2305711/";
    private static final String COMPENDIUM = "https://pacompendium.com/";

    enum Profile {
        MALE("男性", 5), FEMALE("女性", -161);

        final String label;
        final int offset;

        Profile(String label, int offset) {
            this.label = label;
            this.offset = offset;
        }
    }

    record Intensity(String label, String code, double met) {}

    enum Activity {
        STRENGTH("力量训练", "conditioning-exercise",
                new Intensity("常规多动作，每组 8–15 次", "02054", 3.5),
                new Intensity("深蹲或硬拉，慢速或爆发发力", "02052", 5),
                new Intensity("高强度举重或健美训练", "02050", 6)),
        ELLIPTICAL(Training.Exercise.ELLIPTICAL.label, "conditioning-exercise",
                new Intensity("中等强度", "02048", 5), new Intensity("高强度", "02049", 9)),
        INCLINE(Training.Exercise.INCLINE_WALK.label, "walking",
                new Intensity("坡度 1–5%，中速至快走", "17034", 5.3),
                new Intensity("坡度 6–10%，中速至快走", "17035", 7),
                new Intensity("坡度 11–20%，慢速至中速", "17036", 8.8)),
        WALKING("平路步行", "walking",
                new Intensity("中速，约 4.5–5.5 km/h", "17190", 3.8),
                new Intensity("快走，约 5.6–6.3 km/h", "17200", 4.8)),
        RUNNING("跑步", "running",
                new Intensity("约 6.4–6.8 km/h", "12028", 6.5),
                new Intensity("约 8.0–8.4 km/h", "12030", 8.5),
                new Intensity("约 9.7–10.1 km/h", "12050", 9.3)),
        CYCLING("骑行", "bicycling",
                new Intensity("轻松骑行", "01015", 4.3),
                new Intensity("中等强度", "01016", 7),
                new Intensity("高强度", "01017", 9)),
        SWIMMING("游泳", "water-activities",
                new Intensity("自由泳，慢速", "18240", 5.8),
                new Intensity("自由泳，快速", "18230", 9.8)),
        ROWING("划船机", "conditioning-exercise",
                new Intensity("中等强度，低于 100 W", "02071", 5),
                new Intensity("高强度，100–149 W", "02072", 7.5),
                new Intensity("高强度，150–199 W", "02073", 11));

        final String label;
        final String source;
        final List<Intensity> intensities;

        Activity(String label, String section, Intensity... intensities) {
            this.label = label;
            this.source = COMPENDIUM + section + "/";
            this.intensities = List.of(intensities);
        }
    }

    static double resting(double kg, double cm, int age, Profile profile) {
        if (!between(kg, 1, 700) || !between(cm, 50, 300) || age < 19 || age > 78 || profile == null) {
            throw new IllegalArgumentException("年龄、身高、体重或公式参数无效");
        }
        double kcal = 10 * kg + 6.25 * cm - 5 * age + profile.offset;
        if (kcal <= 0) throw new IllegalArgumentException("此参数组合无法得到有效估算");
        return kcal;
    }

    static double activity(double kg, double minutes, Intensity intensity) {
        if (!between(kg, 1, 700) || !between(minutes, .01, 1440) || intensity == null) {
            throw new IllegalArgumentException("体重、时长或强度无效");
        }
        return intensity.met() * kg * minutes / 60;
    }

    private static boolean between(double value, double low, double high) {
        return Double.isFinite(value) && value >= low && value <= high;
    }

    private EnergyEstimate() {}
}
