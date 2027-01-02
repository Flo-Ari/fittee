use std::{
    collections::{BTreeMap, BTreeSet},
    fs::{self, File, OpenOptions},
    io::{self, Read, Write},
    path::{Path, PathBuf},
};

use chrono::{Datelike, Local, NaiveDate};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use thiserror::Error;
use uuid::Uuid;

use crate::training::{Exercise, Part, Record, Session};

pub const MAX_BYTES: usize = 12 * 1024 * 1024;
const LEGACY: &str = "fittee.json";
const CURRENT: &str = "fittee.v4.json";

#[derive(Debug, Error)]
pub enum Error {
    #[error("无法读取或写入本机数据")]
    Io(#[from] io::Error),
    #[error("备份内容格式无效")]
    Json(#[from] serde_json::Error),
    #[error("{0}")]
    Invalid(&'static str),
}

type Result<T> = std::result::Result<T, Error>;

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Day {
    pub weight_kg: Option<f64>,
    pub parts: BTreeSet<Part>,
    #[serde(default)]
    pub manual_parts: bool,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Favorites {
    pub foods: BTreeSet<String>,
    pub exercises: BTreeSet<Exercise>,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Preferences {
    pub monday_first: bool,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Data {
    pub days: BTreeMap<NaiveDate, Day>,
    pub sessions: Vec<Session>,
    pub favorites: Favorites,
    pub preferences: Preferences,
}

#[derive(Serialize, Deserialize)]
struct Backup {
    format: String,
    version: u32,
    days: Vec<DayEntry>,
    sessions: Vec<Session>,
    favorites: Option<Favorites>,
    preferences: Preferences,
}

#[derive(Serialize, Deserialize)]
struct DayEntry {
    date: NaiveDate,
    #[serde(flatten)]
    day: Day,
}

impl Default for Data {
    fn default() -> Self {
        Self {
            days: BTreeMap::new(),
            sessions: Vec::new(),
            favorites: Favorites {
                foods: BTreeSet::new(),
                exercises: BTreeSet::new(),
            },
            preferences: Preferences { monday_first: true },
        }
    }
}

impl Data {
    pub fn legacy_workout(&mut self, date: NaiveDate, mut exercises: Vec<Record>) -> Result<bool> {
        validate_date(date)?;
        if exercises.is_empty() {
            return Ok(false);
        }
        let signature = serde_json::to_vec(&(date, &exercises))?;
        let id = Uuid::new_v5(&Uuid::NAMESPACE_OID, &signature);
        if self.sessions.iter().any(|session| {
            session.id == id
                || (session.id.get_version_num() == 3
                    && session.date == date
                    && session.start.is_none()
                    && session.end.is_none()
                    && session.exercises.len() == exercises.len()
                    && session
                        .exercises
                        .iter()
                        .zip(&exercises)
                        .all(|(old, draft)| {
                            old.exercise == draft.exercise && old.sets == draft.sets
                        }))
        }) {
            return Ok(false);
        }
        for (index, record) in exercises.iter_mut().enumerate() {
            record.validate()?;
            record.id = Uuid::new_v5(&id, &(index as u64).to_le_bytes());
        }
        self.sessions.push(Session {
            id,
            date,
            saved_at: Local::now().timestamp_millis(),
            start: None,
            end: None,
            exercises,
        });
        Ok(true)
    }

    pub fn decode(bytes: &[u8]) -> Result<Self> {
        if bytes.len() > MAX_BYTES {
            return Err(Error::Invalid("备份文件过大"));
        }
        let Backup {
            format,
            version,
            days,
            mut sessions,
            favorites,
            preferences,
        } = serde_json::from_slice(bytes)?;
        if format != "fittee-backup" || !(1..=4).contains(&version) {
            return Err(Error::Invalid("此版本无法恢复该备份格式"));
        }
        let mut result = Self {
            sessions: Vec::new(),
            preferences,
            ..Self::default()
        };
        if version >= 2 {
            result.favorites = favorites.ok_or(Error::Invalid("备份缺少收藏"))?;
            if result
                .favorites
                .foods
                .iter()
                .any(|name| name.trim().is_empty() || name.encode_utf16().count() > 200)
                || result
                    .favorites
                    .exercises
                    .iter()
                    .any(|exercise| exercise.info().legacy)
            {
                return Err(Error::Invalid("无效收藏"));
            }
        }
        for DayEntry { date, mut day } in days {
            validate_date(date)?;
            if version < 3 {
                day.manual_parts = !day.parts.is_empty();
            }
            validate_day(&day)?;
            if result.days.insert(date, day).is_some() {
                return Err(Error::Invalid("备份包含重复日期"));
            }
        }
        let mut sessions_seen = BTreeSet::new();
        let mut records_seen = BTreeSet::new();
        for session in &mut sessions {
            validate_date(session.date)?;
            if session.saved_at <= 0
                || !sessions_seen.insert(session.id)
                || session.exercises.is_empty()
                || (session.start.is_some() != session.end.is_some())
            {
                return Err(Error::Invalid("无效训练会话"));
            }
            if version == 1 {
                session.start = None;
                session.end = None;
            }
            let mut exercises_seen = BTreeSet::new();
            for record in &mut session.exercises {
                if version < 4 {
                    if !exercises_seen.insert(record.exercise) {
                        return Err(Error::Invalid("旧备份包含重复动作"));
                    }
                    record.id = Uuid::new_v5(&session.id, record.exercise.info().id.as_bytes());
                }
                if record.id.is_nil() || !records_seen.insert(record.id) {
                    return Err(Error::Invalid("无效训练记录编号"));
                }
                record.validate()?;
                if version == 1 && !record.exercise.info().kind.is_work() {
                    return Err(Error::Invalid("无效的版本一训练组"));
                }
            }
        }
        result.sessions = sessions;
        Ok(result)
    }

    pub fn encode(&self) -> Result<Vec<u8>> {
        let backup = Backup {
            format: "fittee-backup".into(),
            version: 4,
            days: self
                .days
                .iter()
                .map(|(&date, day)| DayEntry {
                    date,
                    day: day.clone(),
                })
                .collect(),
            sessions: self.sessions.clone(),
            favorites: Some(self.favorites.clone()),
            preferences: self.preferences.clone(),
        };
        let bytes = serde_json::to_vec(&backup)?;
        if bytes.len() > MAX_BYTES {
            return Err(Error::Invalid("记录超过备份大小上限"));
        }
        Ok(bytes)
    }

    pub fn set_day(&mut self, date: NaiveDate, day: Day) -> Result<()> {
        validate_date(date)?;
        validate_day(&day)?;
        if day.weight_kg.is_none() && !day.manual_parts {
            self.days.remove(&date);
        } else {
            self.days.insert(date, day);
        }
        Ok(())
    }

    pub fn parts(&self, date: NaiveDate) -> BTreeSet<Part> {
        if let Some(day) = self.days.get(&date).filter(|day| day.manual_parts) {
            return day.parts.clone();
        }
        self.sessions
            .iter()
            .filter(|session| session.date == date)
            .flat_map(|session| &session.exercises)
            .flat_map(|record| record.exercise.info().parts.iter().copied())
            .collect()
    }

    pub fn records(&self) -> Vec<(&Session, &Record)> {
        let mut entries: Vec<_> = self
            .sessions
            .iter()
            .flat_map(|session| {
                session
                    .exercises
                    .iter()
                    .map(move |record| (session, record))
            })
            .collect();
        entries.sort_by_key(|(session, _)| (session.date, session.saved_at, session.id));
        entries
    }

    pub fn delete_record(&mut self, id: Uuid) -> bool {
        let Some(index) = self
            .sessions
            .iter()
            .position(|session| session.exercises.iter().any(|record| record.id == id))
        else {
            return false;
        };
        self.sessions[index]
            .exercises
            .retain(|record| record.id != id);
        if self.sessions[index].exercises.is_empty() {
            self.sessions.remove(index);
        }
        true
    }
}

fn validate_date(date: NaiveDate) -> Result<()> {
    if (1900..=9999).contains(&date.year()) {
        Ok(())
    } else {
        Err(Error::Invalid("日期超出范围"))
    }
}

fn validate_day(day: &Day) -> Result<()> {
    if day.weight_kg.is_some_and(|kg| !(1.0..=700.0).contains(&kg)) {
        return Err(Error::Invalid("体重须为 1–700 kg"));
    }
    if !day.manual_parts && !day.parts.is_empty() {
        return Err(Error::Invalid("自动部位不能写入日历"));
    }
    Ok(())
}

pub struct Store {
    pub data: Data,
    root: PathBuf,
}

impl Store {
    pub fn open(root: PathBuf) -> Result<Self> {
        let current = root.join(CURRENT);
        let legacy = root.join(LEGACY);
        let data = match read(&current, MAX_BYTES) {
            Ok(bytes) => Data::decode(&bytes)?,
            Err(Error::Io(error)) if error.kind() == io::ErrorKind::NotFound => {
                match read(&legacy, MAX_BYTES) {
                    Ok(bytes) => {
                        let migrated = Data::decode(&bytes)?;
                        write(&current, &migrated.encode()?)?;
                        migrated
                    }
                    Err(Error::Io(error)) if error.kind() == io::ErrorKind::NotFound => {
                        Data::default()
                    }
                    Err(error) => return Err(error),
                }
            }
            Err(error) => return Err(error),
        };
        Ok(Self { data, root })
    }

    pub fn update(&mut self, edit: impl FnOnce(&mut Data) -> Result<()>) -> Result<()> {
        let mut replacement = self.data.clone();
        edit(&mut replacement)?;
        self.save(replacement)
    }

    fn save(&mut self, replacement: Data) -> Result<()> {
        write(&self.root.join(CURRENT), &replacement.encode()?)?;
        self.data = replacement;
        Ok(())
    }

    pub fn restore(&mut self, replacement: Data) -> Result<()> {
        let directory = self.root.join("snapshots");
        fs::create_dir_all(&directory)?;
        let name = format!(
            "{}_{}.json",
            Local::now().format("%Y-%m-%d_%H-%M-%S-%3f"),
            Uuid::new_v4()
        );
        write(&directory.join(name), &self.data.encode()?)?;
        self.save(replacement)
    }

    pub fn snapshots(&self) -> Vec<PathBuf> {
        let mut files: Vec<_> = fs::read_dir(self.root.join("snapshots"))
            .into_iter()
            .flatten()
            .flatten()
            .filter(|entry| entry.file_type().is_ok_and(|kind| kind.is_file()))
            .map(|entry| entry.path())
            .filter(|path| {
                path.extension()
                    .is_some_and(|extension| extension == "json")
            })
            .collect();
        files.sort_by(|first, second| second.cmp(first));
        files
    }
}

pub fn read(path: &Path, limit: usize) -> Result<Vec<u8>> {
    let mut bytes = Vec::new();
    File::open(path)?
        .take(limit as u64 + 1)
        .read_to_end(&mut bytes)?;
    if bytes.len() > limit {
        return Err(Error::Invalid("文件超过大小上限"));
    }
    Ok(bytes)
}

pub fn read_json<T: DeserializeOwned>(path: &Path, limit: usize) -> Result<T> {
    Ok(serde_json::from_slice(&read(path, limit)?)?)
}

pub fn write_json<T: Serialize>(path: &Path, value: &T) -> Result<()> {
    write(path, &serde_json::to_vec(value)?)
}

pub fn write(path: &Path, bytes: &[u8]) -> Result<()> {
    let directory = path.parent().ok_or(Error::Invalid("无法定位数据目录"))?;
    let temporary = directory.join(format!(".{}.pending", Uuid::new_v4()));
    let mut file = OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(&temporary)?;
    let result = (|| {
        file.write_all(bytes)?;
        file.sync_all()?;
        fs::rename(&temporary, path)?;
        Ok(())
    })();
    if result.is_err() {
        drop(fs::remove_file(&temporary));
    }
    result
}
