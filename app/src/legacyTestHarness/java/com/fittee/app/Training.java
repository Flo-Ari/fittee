package com.fittee.app;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

final class Training {
    enum Part {
        CHEST("胸", "胸"), SHOULDERS("肩", "肩"), BACK("背", "背"), LEGS("腿", "腿"),
        GLUTES("臀", "臀"), BICEPS("二头", "二"), TRICEPS("三头", "三"), CORE("核心", "核"),
        OTHER("其他", "其"), ARMS("手臂（旧记录）", "臂");

        final String label;
        final String mark;

        Part(String label, String mark) {
            this.label = label;
            this.mark = mark;
        }
    }

    enum Kind { WEIGHT, BODYWEIGHT, HOLD, ELLIPTICAL, INCLINE }

    enum Exercise {
        BENCH("哑铃平板卧推", Part.CHEST),
        INCLINE_PRESS("上斜哑铃卧推", Part.CHEST),
        BARBELL_BENCH("杠铃平板卧推", Part.CHEST),
        BARBELL_INCLINE("杠铃上斜卧推", Part.CHEST),
        LAT_WIDE("正手宽距高位下拉", Part.BACK),
        LAT_OVERHAND("正手高位下拉", Part.BACK),
        LAT_UNDERHAND("反手高位下拉", Part.BACK),
        SEATED_ROW("坐姿划船", Part.BACK),
        BARBELL_ROW("俯身杠铃划船", Part.BACK),
        SQUAT("深蹲", Part.LEGS, Part.GLUTES),
        SMITH_SQUAT("史密斯杠铃深蹲", Part.LEGS, Part.GLUTES),
        SPLIT_SQUAT("保加利亚深蹲", Part.LEGS, Part.GLUTES),
        LEG_PRESS("腿举", Part.LEGS),
        RDL("罗马尼亚硬拉", Part.LEGS),
        HIP_THRUST("臀推", Part.GLUTES),
        HIP_ABDUCTION("髋外展", Part.GLUTES),
        HIP_ADDUCTION("内收肌", Part.LEGS),
        SEATED_DUMBBELL_PRESS("坐姿哑铃推肩", Part.SHOULDERS),
        DUMBBELL_PRESS("哑铃实力推", Part.SHOULDERS),
        BARBELL_PRESS("杠铃实力推", Part.SHOULDERS),
        SEATED_BARBELL_PRESS("坐姿杠铃推肩", Part.SHOULDERS),
        LATERAL_RAISE("侧平举", Part.SHOULDERS),
        FACE_PULL("绳索面拉", Part.SHOULDERS, Part.BACK),
        REVERSE_FLY("俯身飞鸟", Part.SHOULDERS, Part.BACK),
        CURL("弯举", Part.BICEPS),
        PUSHDOWN("直臂下压", Part.BACK, Part.TRICEPS),
        PEC_DECK("器械夹胸", Part.CHEST),
        LOW_CHEST_FLY("绳索夹下胸", Part.CHEST),
        PUSHUP("俯卧撑", Kind.BODYWEIGHT, Part.CHEST),
        PULLUP_WIDE("宽距引体向上", Kind.BODYWEIGHT, Part.BACK),
        PULLUP_NARROW("窄距引体向上", Kind.BODYWEIGHT, Part.BACK),
        PULLUP_OVERHAND("正手引体向上", Kind.BODYWEIGHT, Part.BACK),
        PULLUP_NEUTRAL("对握引体向上", Kind.BODYWEIGHT, Part.BACK),
        PULLUP_UNDERHAND("反手引体向上", Kind.BODYWEIGHT, Part.BACK),
        DIPS("双杠臂屈伸", Kind.BODYWEIGHT, Part.CHEST, Part.TRICEPS),
        EXTENSION("山羊挺身", Kind.BODYWEIGHT, Part.BACK, Part.GLUTES),
        HANG("单挂", Kind.HOLD, Part.OTHER),
        PLANK("平板支撑", Kind.HOLD, Part.CORE),
        ELLIPTICAL("椭圆机", Kind.ELLIPTICAL, Part.OTHER),
        INCLINE_WALK("爬坡", Kind.INCLINE, Part.OTHER),

        LAT_PULLDOWN("高位下拉（旧记录）", Kind.WEIGHT, true, Part.BACK),
        PULLUP("引体向上（旧记录）", Kind.BODYWEIGHT, true, Part.BACK),
        SHOULDER_PRESS("肩推（旧记录）", Kind.WEIGHT, true, Part.SHOULDERS);

        final String label;
        final Set<Part> parts;
        final String partLabels;
        final Kind kind;
        final boolean legacy;

        Exercise(String label, Part... parts) {
            this(label, Kind.WEIGHT, false, parts);
        }

        Exercise(String label, Kind kind, Part... parts) {
            this(label, kind, false, parts);
        }

        Exercise(String label, Kind kind, boolean legacy, Part... parts) {
            this.label = label;
            this.parts = Set.of(parts);
            this.partLabels = String.join("、", java.util.Arrays.stream(parts).map(part -> part.label).collect(java.util.stream.Collectors.toList()));
            this.kind = kind;
            this.legacy = legacy;
        }
    }

    sealed interface SetRecord permits WorkSet, TimedSet, InclineSet {}

    record WorkSet(double kg, int reps) implements SetRecord {
        WorkSet {
            if (!inRange(kg, 0, 2000) || reps < 1 || reps > 999) {
                throw new IllegalArgumentException("重量须为 0–2000 kg，次数须为 1–999 的整数");
            }
        }
    }

    record TimedSet(int seconds) implements SetRecord {
        TimedSet {
            if (seconds < 1 || seconds > 86_400) throw new IllegalArgumentException("时间须为 1 秒至 24 小时");
        }
    }

    record InclineSet(double grade, double speed, TimedSet duration) implements SetRecord {
        InclineSet {
            if (!inRange(grade, 0, 100) || !inRange(speed, 0.01, 100) || duration == null) {
                throw new IllegalArgumentException("坡度须为 0–100%，速度须为 0.01–100 km/h");
            }
            if (grade == 0) grade = 0;
        }
    }

    private static boolean inRange(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }

    record ExerciseLog(Exercise exercise, List<SetRecord> sets) {
        ExerciseLog {
            sets = List.copyOf(sets);
            if (sets.isEmpty()) throw new IllegalArgumentException("至少记录一组");
            for (SetRecord set : sets) {
                boolean valid = switch (exercise.kind) {
                    case WEIGHT, BODYWEIGHT -> set instanceof WorkSet;
                    case HOLD, ELLIPTICAL -> set instanceof TimedSet;
                    case INCLINE -> set instanceof InclineSet;
                };
                if (!valid) throw new IllegalArgumentException("记录类型与动作不匹配");
            }
        }
    }

    record Session(String id, LocalDate date, long savedAt, LocalTime start, LocalTime end,
                   List<ExerciseLog> exercises) {
        Session {
            exercises = List.copyOf(exercises);
            if ((start == null) != (end == null)) throw new IllegalArgumentException("训练需要开始与结束时间");
        }

        Session(String id, LocalDate date, long savedAt, List<ExerciseLog> exercises) {
            this(id, date, savedAt, null, null, exercises);
        }

        boolean overnight() {
            return start != null && end.isBefore(start);
        }

        int setCount() {
            return exercises.stream().mapToInt(log -> log.sets().size()).sum();
        }
    }

    record History(Session session, ExerciseLog log, WorkSet heaviest, WorkSet unweighted) {}

    static List<History> history(List<Session> sessions, Exercise exercise) {
        List<History> points = new ArrayList<>();
        boolean bodyweight = exercise.kind == Kind.BODYWEIGHT;
        for (Session session : sessions) {
            for (ExerciseLog log : session.exercises()) {
                if (log.exercise() != exercise) continue;
                var weights = log.sets().stream().filter(WorkSet.class::isInstance).map(WorkSet.class::cast).collect(java.util.stream.Collectors.toList());
                WorkSet heaviest = weights.stream()
                        .filter(set -> !bodyweight || set.kg() > 0)
                        .max(Comparator.comparingDouble(WorkSet::kg).thenComparingInt(WorkSet::reps))
                        .orElse(null);
                WorkSet unweighted = bodyweight ? weights.stream()
                        .filter(set -> set.kg() == 0)
                        .max(Comparator.comparingInt(WorkSet::reps)).orElse(null) : null;
                points.add(new History(session, log, heaviest, unweighted));
            }
        }
        points.sort(Comparator.comparing((History point) -> point.session().date())
                .thenComparingLong(point -> point.session().savedAt())
                .thenComparing(point -> point.session().id()));
        return points;
    }

    static History previous(List<Session> sessions, Exercise exercise, LocalDate date, String currentId) {
        List<History> history = history(sessions, exercise);
        for (int i = history.size() - 1; i >= 0; i--) {
            History point = history.get(i);
            if (!point.session().date().isAfter(date) && !point.session().id().equals(currentId)) return point;
        }
        return null;
    }

    private Training() {}
}
