use chrono::{NaiveDate, NaiveTime};
use serde::{Deserialize, Serialize};
use uuid::Uuid;

use crate::store::Error;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Part {
    Chest,
    Shoulders,
    Back,
    Legs,
    Glutes,
    Biceps,
    Triceps,
    Core,
    Other,
    Arms,
}

impl Part {
    pub const ALL: [Self; 10] = [
        Self::Chest,
        Self::Shoulders,
        Self::Back,
        Self::Legs,
        Self::Glutes,
        Self::Biceps,
        Self::Triceps,
        Self::Core,
        Self::Other,
        Self::Arms,
    ];

    pub fn label(self) -> &'static str {
        [
            "胸",
            "肩",
            "背",
            "腿",
            "臀",
            "二头",
            "三头",
            "核心",
            "其他",
            "手臂（旧记录）",
        ][self as usize]
    }

    pub fn mark(self) -> &'static str {
        ["胸", "肩", "背", "腿", "臀", "二", "三", "核", "其", "臂"][self as usize]
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Weight,
    Bodyweight,
    Hold,
    Elliptical,
    Incline,
}

impl Kind {
    pub fn is_work(self) -> bool {
        matches!(self, Kind::Weight | Kind::Bodyweight)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
pub enum Exercise {
    #[serde(rename = "BENCH")]
    Bench,
    #[serde(rename = "INCLINE_PRESS")]
    InclinePress,
    #[serde(rename = "BARBELL_BENCH")]
    BarbellBench,
    #[serde(rename = "BARBELL_INCLINE")]
    BarbellIncline,
    #[serde(rename = "LAT_WIDE")]
    LatWide,
    #[serde(rename = "LAT_OVERHAND")]
    LatOverhand,
    #[serde(rename = "LAT_UNDERHAND")]
    LatUnderhand,
    #[serde(rename = "SEATED_ROW")]
    SeatedRow,
    #[serde(rename = "BARBELL_ROW")]
    BarbellRow,
    #[serde(rename = "SQUAT")]
    Squat,
    #[serde(rename = "SMITH_SQUAT")]
    SmithSquat,
    #[serde(rename = "SPLIT_SQUAT")]
    SplitSquat,
    #[serde(rename = "LEG_PRESS")]
    LegPress,
    #[serde(rename = "RDL")]
    Rdl,
    #[serde(rename = "HIP_THRUST")]
    HipThrust,
    #[serde(rename = "HIP_ABDUCTION")]
    HipAbduction,
    #[serde(rename = "HIP_ADDUCTION")]
    HipAdduction,
    #[serde(rename = "SEATED_DUMBBELL_PRESS")]
    SeatedDumbbellPress,
    #[serde(rename = "DUMBBELL_PRESS")]
    DumbbellPress,
    #[serde(rename = "BARBELL_PRESS")]
    BarbellPress,
    #[serde(rename = "SEATED_BARBELL_PRESS")]
    SeatedBarbellPress,
    #[serde(rename = "LATERAL_RAISE")]
    LateralRaise,
    #[serde(rename = "FACE_PULL")]
    FacePull,
    #[serde(rename = "REVERSE_FLY")]
    ReverseFly,
    #[serde(rename = "CURL")]
    Curl,
    #[serde(rename = "PUSHDOWN")]
    Pushdown,
    #[serde(rename = "PEC_DECK")]
    PecDeck,
    #[serde(rename = "LOW_CHEST_FLY")]
    LowChestFly,
    #[serde(rename = "PUSHUP")]
    Pushup,
    #[serde(rename = "PULLUP_WIDE")]
    PullupWide,
    #[serde(rename = "PULLUP_NARROW")]
    PullupNarrow,
    #[serde(rename = "PULLUP_OVERHAND")]
    PullupOverhand,
    #[serde(rename = "PULLUP_NEUTRAL")]
    PullupNeutral,
    #[serde(rename = "PULLUP_UNDERHAND")]
    PullupUnderhand,
    #[serde(rename = "DIPS")]
    Dips,
    #[serde(rename = "EXTENSION")]
    Extension,
    #[serde(rename = "HANG")]
    Hang,
    #[serde(rename = "PLANK")]
    Plank,
    #[serde(rename = "ELLIPTICAL")]
    Elliptical,
    #[serde(rename = "INCLINE_WALK")]
    InclineWalk,
    #[serde(rename = "LAT_PULLDOWN")]
    LatPulldown,
    #[serde(rename = "PULLUP")]
    Pullup,
    #[serde(rename = "SHOULDER_PRESS")]
    ShoulderPress,
}

pub struct ExerciseInfo {
    pub exercise: Exercise,
    pub id: &'static str,
    pub label: &'static str,
    pub kind: Kind,
    pub legacy: bool,
    pub parts: &'static [Part],
}

pub const EXERCISES: &[ExerciseInfo] = &[
    ExerciseInfo {
        exercise: Exercise::Bench,
        id: "BENCH",
        label: "哑铃平板卧推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::InclinePress,
        id: "INCLINE_PRESS",
        label: "上斜哑铃卧推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::BarbellBench,
        id: "BARBELL_BENCH",
        label: "杠铃平板卧推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::BarbellIncline,
        id: "BARBELL_INCLINE",
        label: "杠铃上斜卧推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::LatWide,
        id: "LAT_WIDE",
        label: "正手宽距高位下拉",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::LatOverhand,
        id: "LAT_OVERHAND",
        label: "正手高位下拉",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::LatUnderhand,
        id: "LAT_UNDERHAND",
        label: "反手高位下拉",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::SeatedRow,
        id: "SEATED_ROW",
        label: "坐姿划船",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::BarbellRow,
        id: "BARBELL_ROW",
        label: "俯身杠铃划船",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::Squat,
        id: "SQUAT",
        label: "深蹲",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs, Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::SmithSquat,
        id: "SMITH_SQUAT",
        label: "史密斯杠铃深蹲",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs, Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::SplitSquat,
        id: "SPLIT_SQUAT",
        label: "保加利亚深蹲",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs, Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::LegPress,
        id: "LEG_PRESS",
        label: "腿举",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs],
    },
    ExerciseInfo {
        exercise: Exercise::Rdl,
        id: "RDL",
        label: "罗马尼亚硬拉",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs],
    },
    ExerciseInfo {
        exercise: Exercise::HipThrust,
        id: "HIP_THRUST",
        label: "臀推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::HipAbduction,
        id: "HIP_ABDUCTION",
        label: "髋外展",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::HipAdduction,
        id: "HIP_ADDUCTION",
        label: "内收肌",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Legs],
    },
    ExerciseInfo {
        exercise: Exercise::SeatedDumbbellPress,
        id: "SEATED_DUMBBELL_PRESS",
        label: "坐姿哑铃推肩",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders],
    },
    ExerciseInfo {
        exercise: Exercise::DumbbellPress,
        id: "DUMBBELL_PRESS",
        label: "哑铃实力推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders],
    },
    ExerciseInfo {
        exercise: Exercise::BarbellPress,
        id: "BARBELL_PRESS",
        label: "杠铃实力推",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders],
    },
    ExerciseInfo {
        exercise: Exercise::SeatedBarbellPress,
        id: "SEATED_BARBELL_PRESS",
        label: "坐姿杠铃推肩",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders],
    },
    ExerciseInfo {
        exercise: Exercise::LateralRaise,
        id: "LATERAL_RAISE",
        label: "侧平举",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders],
    },
    ExerciseInfo {
        exercise: Exercise::FacePull,
        id: "FACE_PULL",
        label: "绳索面拉",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders, Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::ReverseFly,
        id: "REVERSE_FLY",
        label: "俯身飞鸟",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Shoulders, Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::Curl,
        id: "CURL",
        label: "弯举",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Biceps],
    },
    ExerciseInfo {
        exercise: Exercise::Pushdown,
        id: "PUSHDOWN",
        label: "直臂下压",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Back, Part::Triceps],
    },
    ExerciseInfo {
        exercise: Exercise::PecDeck,
        id: "PEC_DECK",
        label: "器械夹胸",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::LowChestFly,
        id: "LOW_CHEST_FLY",
        label: "绳索夹下胸",
        kind: Kind::Weight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::Pushup,
        id: "PUSHUP",
        label: "俯卧撑",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Chest],
    },
    ExerciseInfo {
        exercise: Exercise::PullupWide,
        id: "PULLUP_WIDE",
        label: "宽距引体向上",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::PullupNarrow,
        id: "PULLUP_NARROW",
        label: "窄距引体向上",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::PullupOverhand,
        id: "PULLUP_OVERHAND",
        label: "正手引体向上",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::PullupNeutral,
        id: "PULLUP_NEUTRAL",
        label: "对握引体向上",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::PullupUnderhand,
        id: "PULLUP_UNDERHAND",
        label: "反手引体向上",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::Dips,
        id: "DIPS",
        label: "双杠臂屈伸",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Chest, Part::Triceps],
    },
    ExerciseInfo {
        exercise: Exercise::Extension,
        id: "EXTENSION",
        label: "山羊挺身",
        kind: Kind::Bodyweight,
        legacy: false,
        parts: &[Part::Back, Part::Glutes],
    },
    ExerciseInfo {
        exercise: Exercise::Hang,
        id: "HANG",
        label: "单挂",
        kind: Kind::Hold,
        legacy: false,
        parts: &[Part::Other],
    },
    ExerciseInfo {
        exercise: Exercise::Plank,
        id: "PLANK",
        label: "平板支撑",
        kind: Kind::Hold,
        legacy: false,
        parts: &[Part::Core],
    },
    ExerciseInfo {
        exercise: Exercise::Elliptical,
        id: "ELLIPTICAL",
        label: "椭圆机",
        kind: Kind::Elliptical,
        legacy: false,
        parts: &[Part::Other],
    },
    ExerciseInfo {
        exercise: Exercise::InclineWalk,
        id: "INCLINE_WALK",
        label: "爬坡",
        kind: Kind::Incline,
        legacy: false,
        parts: &[Part::Other],
    },
    ExerciseInfo {
        exercise: Exercise::LatPulldown,
        id: "LAT_PULLDOWN",
        label: "高位下拉（旧记录）",
        kind: Kind::Weight,
        legacy: true,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::Pullup,
        id: "PULLUP",
        label: "引体向上（旧记录）",
        kind: Kind::Bodyweight,
        legacy: true,
        parts: &[Part::Back],
    },
    ExerciseInfo {
        exercise: Exercise::ShoulderPress,
        id: "SHOULDER_PRESS",
        label: "肩推（旧记录）",
        kind: Kind::Weight,
        legacy: true,
        parts: &[Part::Shoulders],
    },
];

impl Exercise {
    pub fn info(self) -> &'static ExerciseInfo {
        &EXERCISES[self as usize]
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(untagged)]
pub enum Set {
    Work {
        kg: f64,
        reps: u32,
    },
    Incline {
        grade: f64,
        speed: f64,
        seconds: u32,
    },
    Timed {
        seconds: u32,
    },
}

impl Set {
    pub fn valid(&self, kind: Kind) -> bool {
        match (self, kind) {
            (Self::Work { kg, reps }, Kind::Weight | Kind::Bodyweight) => {
                (0.0..=2000.0).contains(kg) && (1..=999).contains(reps)
            }
            (Self::Timed { seconds }, Kind::Hold | Kind::Elliptical) => {
                (1..=86_400).contains(seconds)
            }
            (
                Self::Incline {
                    grade,
                    speed,
                    seconds,
                },
                Kind::Incline,
            ) => {
                (0.0..=100.0).contains(grade)
                    && (0.01..=100.0).contains(speed)
                    && (1..=86_400).contains(seconds)
            }
            _ => false,
        }
    }

    pub fn label(&self) -> String {
        match self {
            Self::Work { kg, reps } => format!("{kg} kg × {reps} 次"),
            Self::Timed { seconds } => duration(*seconds),
            Self::Incline {
                grade,
                speed,
                seconds,
            } => format!("{grade}% · {speed} km/h · {}", duration(*seconds)),
        }
    }
}

pub fn duration(seconds: u32) -> String {
    format!("{}:{:02}", seconds / 60, seconds % 60)
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Record {
    #[serde(default)]
    pub id: Uuid,
    pub exercise: Exercise,
    pub sets: Vec<Set>,
}

impl Record {
    pub fn validate(&self) -> Result<(), Error> {
        if self.sets.is_empty()
            || !self
                .sets
                .iter()
                .all(|set| set.valid(self.exercise.info().kind))
        {
            return Err(Error::Invalid("请输入至少一组有效数据"));
        }
        Ok(())
    }

    pub fn best_work(&self, external: bool) -> Option<(f64, u32)> {
        let bodyweight = self.exercise.info().kind == Kind::Bodyweight;
        self.sets
            .iter()
            .filter_map(|set| match set {
                Set::Work { kg, reps } if !bodyweight || (*kg > 0.0) == external => {
                    Some((*kg, *reps))
                }
                _ => None,
            })
            .max_by(|a, b| a.0.total_cmp(&b.0).then(a.1.cmp(&b.1)))
    }

    pub fn longest(&self) -> Option<u32> {
        self.sets
            .iter()
            .filter_map(|set| match set {
                Set::Timed { seconds } => Some(*seconds),
                _ => None,
            })
            .max()
    }
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Session {
    pub id: Uuid,
    pub date: NaiveDate,
    pub saved_at: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub start: Option<NaiveTime>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub end: Option<NaiveTime>,
    pub exercises: Vec<Record>,
}

impl Session {
    pub fn time_label(&self) -> String {
        match (self.start, self.end) {
            (Some(start), Some(end)) => format!(
                "{}–{}{}",
                start.format("%H:%M"),
                end.format("%H:%M"),
                if end < start { "（次日）" } else { "" }
            ),
            _ => "未记录时间".into(),
        }
    }
}
