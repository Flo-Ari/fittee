pub struct Food {
    pub name: &'static str,
    pub group: &'static str,
    pub aliases: &'static str,
    pub portion: &'static str,
    pub grams: f64,
    pub kcal_per_100: u32,
    pub source: &'static str,
}

impl Food {
    pub fn calories(&self, grams: f64) -> Option<f64> {
        (0.0..=100_000.0)
            .contains(&grams)
            .then(|| grams * f64::from(self.kcal_per_100) / 100.0)
    }

    fn rank(&self, term: &str) -> u8 {
        let normalized_name = normalize(self.name);
        let alternatives =
            || std::iter::once(normalized_name.as_str()).chain(self.aliases.split(','));
        if alternatives().any(|name| name == term) {
            0
        } else if alternatives().any(|name| name.starts_with(term)) {
            1
        } else if alternatives().any(|name| name.contains(term)) {
            2
        } else {
            3
        }
    }
}

pub fn foods() -> Vec<Food> {
    include_str!("../../src/main/assets/foods.tsv")
        .lines()
        .map(|line| {
            let columns: Vec<_> = line.split('\t').collect();
            Food {
                name: columns[0],
                group: columns[1],
                aliases: columns[2],
                portion: columns[3],
                grams: columns[4].parse().expect("food portion"),
                kcal_per_100: columns[5].parse().expect("food calories"),
                source: columns[6],
            }
        })
        .collect()
}

pub fn search<'a>(foods: &'a [Food], query: &str, group: Option<&str>) -> Vec<&'a Food> {
    let query = normalize(query);
    let mut hits: Vec<_> = foods
        .iter()
        .filter(|food| group.is_none_or(|group| group == food.group))
        .map(|food| {
            (
                if query.is_empty() {
                    0
                } else {
                    food.rank(&query)
                },
                food,
            )
        })
        .filter(|(rank, _)| *rank < 3)
        .collect();
    hits.sort_by_key(|(rank, _)| *rank);
    hits.into_iter().map(|(_, food)| food).collect()
}

fn normalize(text: &str) -> String {
    text.to_lowercase()
        .chars()
        .filter(|c| !c.is_whitespace())
        .map(|c| match c {
            '(' => '（',
            ')' => '）',
            _ => c,
        })
        .collect()
}

pub struct Activity {
    pub label: &'static str,
    pub section: &'static str,
    pub intensities: &'static [Intensity],
}

pub struct Intensity {
    pub label: &'static str,
    pub code: &'static str,
    pub met: f64,
}

pub const ACTIVITIES: &[Activity] = &[
    Activity {
        label: "力量训练",
        section: "conditioning-exercise",
        intensities: &[
            Intensity {
                label: "常规多动作，每组 8–15 次",
                code: "02054",
                met: 3.5,
            },
            Intensity {
                label: "深蹲或硬拉，慢速或爆发发力",
                code: "02052",
                met: 5.0,
            },
            Intensity {
                label: "高强度举重或健美训练",
                code: "02050",
                met: 6.0,
            },
        ],
    },
    Activity {
        label: "椭圆机",
        section: "conditioning-exercise",
        intensities: &[
            Intensity {
                label: "中等强度",
                code: "02048",
                met: 5.0,
            },
            Intensity {
                label: "高强度",
                code: "02049",
                met: 9.0,
            },
        ],
    },
    Activity {
        label: "爬坡",
        section: "walking",
        intensities: &[
            Intensity {
                label: "坡度 1–5%，中速至快走",
                code: "17034",
                met: 5.3,
            },
            Intensity {
                label: "坡度 6–10%，中速至快走",
                code: "17035",
                met: 7.0,
            },
            Intensity {
                label: "坡度 11–20%，慢速至中速",
                code: "17036",
                met: 8.8,
            },
        ],
    },
    Activity {
        label: "平路步行",
        section: "walking",
        intensities: &[
            Intensity {
                label: "中速，约 4.5–5.5 km/h",
                code: "17190",
                met: 3.8,
            },
            Intensity {
                label: "快走，约 5.6–6.3 km/h",
                code: "17200",
                met: 4.8,
            },
        ],
    },
    Activity {
        label: "跑步",
        section: "running",
        intensities: &[
            Intensity {
                label: "约 6.4–6.8 km/h",
                code: "12028",
                met: 6.5,
            },
            Intensity {
                label: "约 8.0–8.4 km/h",
                code: "12030",
                met: 8.5,
            },
            Intensity {
                label: "约 9.7–10.1 km/h",
                code: "12050",
                met: 9.3,
            },
        ],
    },
    Activity {
        label: "骑行",
        section: "bicycling",
        intensities: &[
            Intensity {
                label: "轻松骑行",
                code: "01015",
                met: 4.3,
            },
            Intensity {
                label: "中等强度",
                code: "01016",
                met: 7.0,
            },
            Intensity {
                label: "高强度",
                code: "01017",
                met: 9.0,
            },
        ],
    },
    Activity {
        label: "游泳",
        section: "water-activities",
        intensities: &[
            Intensity {
                label: "自由泳，慢速",
                code: "18240",
                met: 5.8,
            },
            Intensity {
                label: "自由泳，快速",
                code: "18230",
                met: 9.8,
            },
        ],
    },
    Activity {
        label: "划船机",
        section: "conditioning-exercise",
        intensities: &[
            Intensity {
                label: "中等强度，低于 100 W",
                code: "02071",
                met: 5.0,
            },
            Intensity {
                label: "高强度，100–149 W",
                code: "02072",
                met: 7.5,
            },
            Intensity {
                label: "高强度，150–199 W",
                code: "02073",
                met: 11.0,
            },
        ],
    },
];

pub fn resting(kg: f64, cm: f64, age: u32, male: bool) -> Option<f64> {
    if !(1.0..=700.0).contains(&kg) || !(50.0..=300.0).contains(&cm) || !(19..=78).contains(&age) {
        return None;
    }
    let kcal = 10.0 * kg + 6.25 * cm - 5.0 * f64::from(age) + if male { 5.0 } else { -161.0 };
    (kcal > 0.0).then_some(kcal)
}

pub fn activity(kg: f64, minutes: f64, intensity: &Intensity) -> Option<f64> {
    ((1.0..=700.0).contains(&kg) && (0.01..=1440.0).contains(&minutes))
        .then_some(intensity.met * kg * minutes / 60.0)
}
