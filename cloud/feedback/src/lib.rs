use serde::{Deserialize, Serialize};

#[cfg(target_arch = "wasm32")]
mod runtime;

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
enum Status {
    Pending,
    Sent,
    Rejected,
    Retryable,
}

#[derive(Clone, Serialize, Deserialize)]
struct Operation {
    hash: String,
    status: Status,
}

#[derive(Serialize, Deserialize)]
struct MinuteRate {
    minute: u64,
    count: u32,
}

#[derive(Serialize, Deserialize)]
struct DayRate {
    day: u64,
    count: u32,
}

#[derive(Debug, PartialEq, Eq)]
enum Reservation {
    Replay(u16, Option<&'static str>),
    Acquire {
        minute: u64,
        minute_count: u32,
        day: u64,
        daily_count: u32,
    },
}

fn reserve(
    existing: Option<Operation>,
    hash: &str,
    now: u64,
    retry_after: Option<u64>,
    minute_rate: Option<MinuteRate>,
    day_rate: Option<DayRate>,
) -> Reservation {
    if let Some(existing) = existing {
        if existing.hash != hash {
            return Reservation::Replay(409, Some("conflict"));
        }
        match existing.status {
            Status::Sent => return Reservation::Replay(200, Some("sent")),
            Status::Rejected => return Reservation::Replay(422, Some("rejected")),
            Status::Pending => return Reservation::Replay(202, None),
            Status::Retryable => {}
        }
    }
    let minute = now / 60_000;
    let day = now / 86_400_000;
    let minute_count = minute_rate
        .filter(|rate| rate.minute == minute)
        .map_or(0, |rate| rate.count);
    let daily_count = day_rate
        .filter(|rate| rate.day == day)
        .map_or(0, |rate| rate.count);
    if now < retry_after.unwrap_or(0) || minute_count >= 12 || daily_count >= 60 {
        return Reservation::Replay(429, None);
    }
    Reservation::Acquire {
        minute,
        minute_count: minute_count + 1,
        day,
        daily_count: daily_count + 1,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn daily_quota_and_replay() {
        let mut day_rate = None;
        for i in 0..60 {
            let Reservation::Acquire {
                day, daily_count, ..
            } = reserve(None, "fixture", i * 60_000, None, None, day_rate)
            else {
                panic!("request {i} should reserve");
            };
            day_rate = Some(DayRate {
                day,
                count: daily_count,
            });
        }
        assert_eq!(
            reserve(None, "fixture", 60 * 60_000, None, None, day_rate),
            Reservation::Replay(429, None)
        );
        assert_eq!(
            reserve(
                Some(Operation {
                    hash: "fixture".into(),
                    status: Status::Pending
                }),
                "fixture",
                60 * 60_000,
                None,
                None,
                Some(DayRate { day: 0, count: 60 })
            ),
            Reservation::Replay(202, None),
        );
        assert_eq!(
            reserve(
                None,
                "fixture",
                86_400_000,
                None,
                None,
                Some(DayRate { day: 0, count: 60 })
            ),
            Reservation::Acquire {
                minute: 1440,
                minute_count: 1,
                day: 1,
                daily_count: 1
            }
        );
    }
}
