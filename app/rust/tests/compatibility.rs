use std::fs;

use chrono::NaiveDate;
use fittee::{
    catalog,
    store::{Data, Store},
    training::{Exercise, Part, Record, Set},
};
use serde_json::{Value, json};
use uuid::Uuid;

fn legacy_backup(version: u32) -> Value {
    let mut value = json!({
        "format": "fittee-backup",
        "version": version,
        "days": [
            {"date": "2026-12-29", "weightKg": 71.8, "parts": []},
            {"date": "2026-12-30", "weightKg": null, "parts": ["ARMS"]}
        ],
        "sessions": [{
            "id": "43303728-d740-4859-9a51-7bed6f1bc52c",
            "date": "2026-12-29",
            "savedAt": 1798560000000_u64,
            "exercises": [
                {"exercise": "BENCH", "sets": [{"kg": 16.5, "reps": 10}, {"kg": 16.5, "reps": 12}]},
                {"exercise": "PUSHDOWN", "sets": [{"kg": 11, "reps": 9}]}
            ]
        }],
        "preferences": {"mondayFirst": false}
    });
    if version >= 2 {
        value["favorites"] = json!({"foods": ["米饭（熟）"], "exercises": ["BENCH"]});
        value["sessions"][0]["start"] = json!("23:40");
        value["sessions"][0]["end"] = json!("00:15");
        value["sessions"][0]["exercises"].as_array_mut().unwrap().push(
            json!({"exercise": "INCLINE_WALK", "sets": [{"grade": 4, "speed": 4.5, "seconds": 600}]}),
        );
    }
    if version >= 3 {
        value["days"][0]["manualParts"] = json!(false);
        value["days"][1]["manualParts"] = json!(true);
        value["days"]
            .as_array_mut()
            .unwrap()
            .push(json!({"date": "2026-12-31", "weightKg": 72, "parts": [], "manualParts": true}));
    }
    value
}

#[test]
fn all_legacy_backups_keep_values_and_stable_ids() {
    let automatic = NaiveDate::from_ymd_opt(2026, 12, 29).unwrap();
    let manual = automatic.succ_opt().unwrap();
    let mut ids = None;
    for version in 1..=3 {
        let original = serde_json::to_vec(&legacy_backup(version)).unwrap();
        let migrated = Data::decode(&original).unwrap();
        assert!(!migrated.preferences.monday_first);
        assert_eq!(migrated.days[&automatic].weight_kg, Some(71.8));
        assert_eq!(migrated.parts(manual), [Part::Arms].into());
        assert_eq!(
            migrated.parts(automatic),
            [Part::Chest, Part::Back, Part::Triceps]
                .into_iter()
                .chain((version >= 2).then_some(Part::Other))
                .collect()
        );
        let logs = &migrated.sessions[0].exercises;
        assert_eq!(logs[0].best_work(true), Some((16.5, 12)));
        let common = [logs[0].id, logs[1].id];
        assert!(!common[0].is_nil());
        assert_ne!(common[0], common[1]);
        assert_eq!(*ids.get_or_insert(common), common);
        if version >= 2 {
            assert!(migrated.favorites.foods.contains("米饭（熟）"));
            assert!(migrated.favorites.exercises.contains(&Exercise::Bench));
            assert!(migrated.sessions[0].time_label().ends_with("（次日）"));
            assert_eq!(
                logs[2].sets,
                vec![Set::Incline {
                    grade: 4.0,
                    speed: 4.5,
                    seconds: 600
                }]
            );
        }
        if version == 3 {
            assert!(migrated.days[&manual.succ_opt().unwrap()].manual_parts);
        }
        assert_eq!(Data::decode(&migrated.encode().unwrap()).unwrap(), migrated);
    }
}

#[test]
fn failed_migration_can_retry_and_cold_open_keeps_single_record_deletion() {
    let directory = tempfile::tempdir().unwrap();
    let root = directory.path();
    let old = root.join("fittee.json");
    let active = root.join("fittee.v4.json");
    let original = serde_json::to_vec(&legacy_backup(3)).unwrap();
    fs::write(&old, b"broken").unwrap();
    assert!(Store::open(root.into()).is_err());
    assert_eq!(fs::read(&old).unwrap(), b"broken");
    assert!(!active.exists());

    fs::write(&old, &original).unwrap();
    let mut store = Store::open(root.into()).unwrap();
    let records = &store.data.sessions[0].exercises;
    let keep = records[0].id;
    let delete = records[1].id;
    let mut repeat = records[0].clone();
    repeat.id = Uuid::new_v4();
    let date = store.data.sessions[0].date;
    store
        .update(|data| {
            data.sessions[0].exercises.push(repeat.clone());
            assert!(data.delete_record(delete));
            Ok(())
        })
        .unwrap();
    assert_eq!(fs::read(&old).unwrap(), original);
    let cold = Store::open(root.into()).unwrap();
    let session = &cold.data.sessions[0];
    assert!(session.exercises.iter().any(|log| log.id == keep));
    assert!(session.exercises.iter().any(|log| log.id == repeat.id));
    assert!(session.exercises.iter().all(|log| log.id != delete));
    assert!(!cold.data.parts(date).contains(&Part::Back));
    assert_eq!(store.data, cold.data);

    fs::remove_file(&active).unwrap();
    fs::create_dir(&active).unwrap();
    assert!(
        store
            .update(|data| {
                data.delete_record(keep);
                Ok(())
            })
            .is_err()
    );
    assert!(
        store
            .data
            .records()
            .iter()
            .any(|(_, record)| record.id == keep)
    );
    assert_eq!(fs::read(&old).unwrap(), original);
}

#[test]
fn restore_creates_a_compatible_recovery_snapshot() {
    let directory = tempfile::tempdir().unwrap();
    let mut store = Store::open(directory.path().into()).unwrap();
    let old = Data::decode(&serde_json::to_vec(&legacy_backup(2)).unwrap()).unwrap();
    store.restore(old.clone()).unwrap();
    store.restore(Data::default()).unwrap();
    let saved = store.snapshots();
    assert_eq!(saved.len(), 2);
    assert!(
        saved
            .iter()
            .any(|path| Data::decode(&fs::read(path).unwrap()).unwrap() == old)
    );
    assert_eq!(
        Store::open(directory.path().into()).unwrap().data,
        Data::default()
    );
}

#[test]
fn catalog_search_keeps_portions_and_existing_estimators() {
    let foods = catalog::foods();
    let matches = catalog::search(&foods, "白 米饭", Some("主食"));
    assert_eq!(matches[0].name, "米饭（熟）");
    assert_eq!(matches[0].grams, 150.0);
    assert_eq!(matches[0].calories(150.0 * 1.5), Some(292.5));
    assert_eq!(catalog::resting(71.0, 175.0, 30, true), Some(1658.75));
    assert_eq!(
        catalog::activity(70.0, 30.0, &catalog::ACTIVITIES[0].intensities[0]),
        Some(122.5)
    );
}

#[test]
fn older_android_activity_drafts_are_imported_once() {
    let mut data = Data::default();
    let date = NaiveDate::from_ymd_opt(2026, 12, 29).unwrap();
    let draft = vec![Record {
        id: Uuid::nil(),
        exercise: Exercise::Bench,
        sets: vec![Set::Work { kg: 15.0, reps: 12 }],
    }];
    assert!(data.legacy_workout(date, draft.clone()).unwrap());
    let id = data.sessions[0].exercises[0].id;
    let mut reopened = Data::decode(&data.encode().unwrap()).unwrap();
    assert!(!reopened.legacy_workout(date, draft).unwrap());
    assert_eq!(reopened.sessions[0].exercises[0].id, id);
}
