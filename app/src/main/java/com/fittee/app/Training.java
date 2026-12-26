package com.fittee.app;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class Training {
    enum Part {
        CHEST("胸"), BACK("背"), LEGS("腿"), GLUTES("臀"), SHOULDERS("肩"), ARMS("手臂"), CORE("核心");

        final String label;

        Part(String label) {
            this.label = label;
        }
    }

    enum Exercise {
        BENCH("卧推", Part.CHEST, "p", false),
        INCLINE_PRESS("上斜哑铃卧推", Part.CHEST, "q", false),
        LAT_PULLDOWN("高位下拉", Part.BACK, "v", false),
        SEATED_ROW("坐姿划船", Part.BACK, "r", false),
        SQUAT("深蹲", Part.LEGS, "s", false),
        LEG_PRESS("腿举", Part.LEGS, "g", false),
        RDL("罗马尼亚硬拉", Part.LEGS, "d", false),
        HIP_THRUST("臀推", Part.GLUTES, "h", false),
        SHOULDER_PRESS("肩推", Part.SHOULDERS, "o", false),
        LATERAL_RAISE("侧平举", Part.SHOULDERS, "l", false),
        CURL("弯举", Part.ARMS, "c", false),
        PUSHDOWN("下压", Part.ARMS, "u", false),
        PUSHUP("俯卧撑", Part.CHEST, "f", true),
        PULLUP("引体向上", Part.BACK, "t", true);

        final String label;
        final Part part;
        final String icon;
        final boolean bodyweight;

        Exercise(String label, Part part, String icon, boolean bodyweight) {
            this.label = label;
            this.part = part;
            this.icon = icon;
            this.bodyweight = bodyweight;
        }
    }

    record WorkSet(double kg, int reps) {
        WorkSet {
            if (!Double.isFinite(kg) || kg < 0 || kg > 2000 || reps < 1 || reps > 999) {
                throw new IllegalArgumentException("重量须为 0–2000 kg，次数须为 1–999 的整数");
            }
        }
    }

    record ExerciseLog(Exercise exercise, List<WorkSet> sets) {
        ExerciseLog {
            sets = List.copyOf(sets);
        }
    }

    record Session(String id, LocalDate date, long savedAt, List<ExerciseLog> exercises) {
        Session {
            exercises = List.copyOf(exercises);
        }

        int setCount() {
            return exercises.stream().mapToInt(log -> log.sets().size()).sum();
        }
    }

    record History(Session session, ExerciseLog log, WorkSet heaviest, WorkSet unweighted) {}

    static List<History> history(List<Session> sessions, Exercise exercise) {
        List<History> points = new ArrayList<>();
        for (Session session : sessions) {
            for (ExerciseLog log : session.exercises()) {
                if (log.exercise() != exercise) continue;
                WorkSet heaviest = log.sets().stream()
                        .filter(set -> !exercise.bodyweight || set.kg() > 0)
                        .max(Comparator.comparingDouble(WorkSet::kg).thenComparingInt(WorkSet::reps))
                        .orElse(null);
                WorkSet unweighted = exercise.bodyweight ? log.sets().stream()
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

    static History previous(List<Session> sessions, Exercise exercise, LocalDate date) {
        List<History> history = history(sessions, exercise);
        for (int i = history.size() - 1; i >= 0; i--) {
            History point = history.get(i);
            if (!point.session().date().isAfter(date)) return point;
        }
        return null;
    }

    private Training() {}
}
