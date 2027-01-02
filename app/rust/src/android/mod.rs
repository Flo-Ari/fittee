mod calendar;
mod energy;
mod fitness;
mod platform;
mod settings;

use std::{
    collections::{BTreeMap, HashMap},
    fs,
    path::PathBuf,
    sync::mpsc::{self, Receiver, Sender},
    time::{Duration, Instant},
};

use android_activity::AndroidApp;
use chrono::{Local, NaiveDate};
use eframe::egui::{
    self, Align, Button, Color32, CornerRadius, Frame, Id, Layout, Margin, RichText, ScrollArea,
    Sense, Stroke, Theme, Ui, pos2, vec2,
};
use serde::{Deserialize, Serialize};
use serde_json::json;
use uuid::Uuid;

use crate::{
    catalog::{self, Food},
    services::{Delivery, Feedback, VisionConfig},
    store::{self, Data, Error, Store},
    training::{Exercise, Kind},
    updates::{self, Manifest, Release},
};

use platform::Platform;

#[unsafe(no_mangle)]
pub fn android_main(native: AndroidApp) {
    android_logger::init_once(
        android_logger::Config::default()
            .with_tag("Fittee")
            .with_max_level(log::LevelFilter::Warn),
    );
    let options = eframe::NativeOptions {
        renderer: eframe::Renderer::Wgpu,
        persist_window: false,
        vsync: true,
        android_app: Some(native.clone()),
        ..Default::default()
    };
    if let Err(error) = eframe::run_native(
        "Fittee",
        options,
        Box::new(move |creation| {
            platform::repaint(Some(creation.egui_ctx.clone()));
            configure_fonts(&creation.egui_ctx);
            Ok(Box::new(Fittee::new(Platform(native), &creation.egui_ctx)))
        }),
    ) {
        log::error!("Android rendering failed: {error}");
    }
    platform::repaint(None);
}

fn configure_fonts(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::default();
    if let Ok(bytes) = fs::read("/system/fonts/NotoSansCJK-Regular.ttc") {
        let mut chinese = egui::FontData::from_owned(bytes);
        chinese.index = 2;
        fonts.font_data.insert("Android CJK".into(), chinese.into());
        for fallback in fonts.families.values_mut() {
            fallback.push("Android CJK".into());
        }
    }
    ctx.set_fonts(fonts);
}

#[derive(Clone, Copy, Debug, Default, Deserialize, Serialize, PartialEq, Eq)]
enum Tab {
    #[default]
    Calendar,
    Fitness,
    Energy,
    Settings,
}

impl Tab {
    const ALL: [Self; 4] = [Self::Calendar, Self::Fitness, Self::Energy, Self::Settings];

    fn title(self) -> &'static str {
        ["日历", "健身", "热量", "设置"][self as usize]
    }
}

#[derive(Clone, Copy, Debug, Default, Deserialize, Serialize, PartialEq, Eq)]
enum FitnessSection {
    #[default]
    Train,
    Records,
    Analysis,
}

#[derive(Clone, Copy, Debug, Default, Deserialize, Serialize, PartialEq, Eq)]
#[serde(rename_all = "UPPERCASE")]
enum Appearance {
    #[default]
    System,
    Light,
    Dark,
}

#[derive(Clone, Debug, Default, Deserialize, Serialize, PartialEq, Eq)]
enum Page {
    #[default]
    Root,
    WeightHistory,
    Session(Uuid),
    Exercise(Exercise),
    Food(String),
    EnergyTool(Option<usize>),
    Settings(SettingsPage),
}

#[derive(Clone, Copy, Debug, Deserialize, Serialize, PartialEq, Eq)]
enum SettingsPage {
    Data,
    Preferences,
    Application,
    Feedback,
    Vision,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(default)]
struct Navigation {
    tab: Tab,
    stacks: [Vec<Page>; 4],
    fitness: FitnessSection,
    exercise_filter: String,
    food_filter: String,
    food_query: String,
    day: NaiveDate,
    month: NaiveDate,
    scroll: BTreeMap<String, f32>,
    appearance: Appearance,
}

impl Default for Navigation {
    fn default() -> Self {
        let today = Local::now().date_naive();
        Self {
            tab: Tab::Calendar,
            stacks: Default::default(),
            fitness: FitnessSection::Train,
            exercise_filter: "全部".into(),
            food_filter: "全部".into(),
            food_query: String::new(),
            day: today,
            month: today,
            scroll: BTreeMap::new(),
            appearance: Appearance::System,
        }
    }
}

#[derive(Clone)]
enum Dialog {
    Timing(Option<Uuid>),
    Weight,
    Training(Exercise, Option<Uuid>),
    Delete(Uuid),
    Import,
    Photo,
    ClearVision,
    Cloud(&'static str, &'static str, bool),
}

enum Event {
    Feedback(Delivery, bool),
    Update(Result<Option<Release>, Error>),
    Download(Result<Manifest, Error>),
    Progress(u32),
    Vision(Result<Vec<String>, Error>),
}

#[derive(Default)]
struct Editor {
    active: Option<(Id, String)>,
    changes: HashMap<Id, String>,
}

impl Editor {
    fn field(
        &mut self,
        ui: &mut Ui,
        platform: &Platform,
        identity: impl std::hash::Hash,
        label: &str,
        value: &mut String,
        kind: &str,
        select_all: bool,
    ) -> bool {
        let id = ui.make_persistent_id(identity);
        let changed = self.changes.remove(&id).is_some_and(|next| {
            let changed = *value != next;
            *value = next;
            changed
        });
        let focused = self
            .active
            .as_ref()
            .is_some_and(|(active, _)| *active == id);
        let display = if kind == "secret" && !value.is_empty() {
            "•".repeat(value.chars().count().min(32))
        } else if value.is_empty() {
            label.into()
        } else {
            value.clone()
        };
        let mut text = RichText::new(display).size(15.0);
        if value.is_empty() {
            text = text.color(ui.visuals().weak_text_color());
        }
        let response = ui.add_sized(
            [
                ui.available_width(),
                if kind == "multiline" { 106.0 } else { 42.0 },
            ],
            Button::new(text).wrap().selected(focused),
        );
        if response.clicked() {
            let native_key = id.value().to_string();
            self.active = Some((id, native_key.clone()));
            let details = json!({"id": native_key, "kind": kind, "selectAll": select_all});
            platform.call("edit", &details.to_string(), value);
        }
        changed
    }

    fn close(&mut self, platform: &Platform) -> bool {
        if self.active.take().is_some() {
            platform.get("hide-ime");
            true
        } else {
            false
        }
    }

    fn receive(&mut self, id: &str, value: &str) {
        if let Some((key, token)) = &self.active
            && token == id
        {
            self.changes.insert(*key, value.to_owned());
        }
    }
}

#[derive(Clone, Default, Deserialize, Serialize)]
struct DraftRow {
    primary: String,
    secondary: String,
    grade: String,
    speed: String,
}

#[derive(Clone, Deserialize, Serialize)]
struct Timing {
    date: String,
    start: String,
    end: String,
    current: Option<Uuid>,
}

#[derive(Deserialize, Serialize)]
struct WorkInProgress {
    training: HashMap<Exercise, Vec<DraftRow>>,
    timing: Timing,
    #[serde(default)]
    attempts: HashMap<Exercise, Uuid>,
}

#[derive(Default, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct LegacyActivityState {
    tab: String,
    page: String,
    date: Option<NaiveDate>,
    month: String,
    exercise_filter: String,
    food_query: String,
    food_group: String,
    energy_category: String,
    training_analysis: bool,
    training_session: Option<Uuid>,
    training_date: Option<NaiveDate>,
    training_start: Option<chrono::NaiveTime>,
    training_end: Option<chrono::NaiveTime>,
    draft_date: Option<NaiveDate>,
    draft_exercises: Vec<crate::training::Record>,
}

impl LegacyActivityState {
    fn restore_view(&self, nav: &mut Navigation) {
        nav.tab = match self.tab.as_str() {
            "TRAINING" => Tab::Fitness,
            "FOOD" => Tab::Energy,
            "SETTINGS" => Tab::Settings,
            _ => Tab::Calendar,
        };
        if let Some(date) = self.date {
            nav.day = date;
            nav.month = date;
        }
        if let Ok(month) = format!("{}-01", self.month).parse() {
            nav.month = month;
        }
        if self.training_analysis {
            nav.fitness = FitnessSection::Analysis;
        }
        if self.exercise_filter == "favorite" {
            nav.exercise_filter = "收藏".into();
        } else if let Ok(part) =
            serde_json::from_value::<crate::training::Part>(json!(self.exercise_filter))
        {
            nav.exercise_filter = part.label().into();
        }
        nav.food_query = self.food_query.clone();
        if !self.food_group.is_empty() {
            nav.food_filter = self.food_group.clone();
        } else if matches!(
            self.energy_category.as_str(),
            "RESTING" | "STRENGTH" | "CARDIO"
        ) {
            nav.food_filter = "计算工具".into();
        }
        if let Some(path) = self.page.strip_prefix("foodDetail/") {
            nav.stacks[Tab::Energy as usize].push(Page::Food(path.to_owned()));
        }
        if let Some(id) = self
            .page
            .strip_prefix("session/")
            .and_then(|id| Uuid::parse_str(id).ok())
        {
            nav.stacks[nav.tab as usize].push(Page::Session(id));
        }
    }

    fn timing(&self) -> Timing {
        match (self.training_date, self.training_start, self.training_end) {
            (Some(date), Some(start), Some(end)) => Timing {
                date: date.to_string(),
                start: start.format("%H:%M").to_string(),
                end: end.format("%H:%M").to_string(),
                current: self.training_session,
            },
            _ => Timing::now(),
        }
    }
}

#[derive(Default, Deserialize)]
struct Insets {
    top: f32,
    bottom: f32,
    left: f32,
    right: f32,
    height: f32,
}

impl Insets {
    fn for_surface(&self, ctx: &egui::Context) -> [f32; 4] {
        let scale = ctx.pixels_per_point();
        let surface = ctx.content_rect().height() * scale;
        let resized = (self.height - surface).max(0.0);
        [
            self.top,
            (self.bottom - resized).max(0.0),
            self.left,
            self.right,
        ]
        .map(|pixels| pixels / scale)
    }
}

struct Fittee {
    platform: Platform,
    store: Result<Store, Error>,
    root: PathBuf,
    cache: PathBuf,
    nav: Navigation,
    nav_dirty: Option<Instant>,
    scroll_key: String,
    scroll_request: Option<bool>,
    dialog: Option<Dialog>,
    message: Option<String>,
    editor: Editor,
    training: HashMap<Exercise, Vec<DraftRow>>,
    attempts: HashMap<Exercise, Uuid>,
    exercise_icons: HashMap<Exercise, Option<egui::TextureHandle>>,
    swipe_origin: Option<egui::Pos2>,
    editing_sets: Vec<DraftRow>,
    timing: Timing,
    timing_draft: Timing,
    weight: String,
    foods: Vec<Food>,
    grams: String,
    portions: String,
    resting: [String; 3],
    male: bool,
    duration: [String; 2],
    intensity: usize,
    feedback: Result<Feedback, Error>,
    sending: bool,
    origin: String,
    version: String,
    version_code: u64,
    update: Option<Release>,
    downloaded: Option<Manifest>,
    update_busy: bool,
    download_progress: Option<u32>,
    restore: Option<Data>,
    photo: Option<PathBuf>,
    photo_texture: Option<egui::TextureHandle>,
    vision: VisionConfig,
    vision_draft: VisionConfig,
    vision_problem: bool,
    vision_busy: bool,
    predictions: Vec<String>,
    tx: Sender<Event>,
    rx: Receiver<Event>,
}

impl Fittee {
    fn new(platform: Platform, ctx: &egui::Context) -> Self {
        let root: PathBuf = platform.get("root").into();
        let cache: PathBuf = platform.get("cache").into();
        let legacy_text = platform.get("legacy-activity");
        let pending_legacy = root.join("legacy-activity.json");
        let current_legacy =
            serde_json::from_str::<LegacyActivityState>(&legacy_text).unwrap_or_default();
        let mut legacy_error = None;
        if !current_legacy.draft_exercises.is_empty()
            && !pending_legacy.exists()
            && let Err(error) = store::write(&pending_legacy, legacy_text.as_bytes())
        {
            legacy_error = Some(error.to_string());
        }
        let nav = match store::read_json(&root.join("navigation.json"), 128 * 1024) {
            Ok(navigation) => navigation,
            Err(_) => {
                let mut nav = Navigation {
                    appearance: match platform.get("theme").as_str() {
                        "DARK" => Appearance::Dark,
                        "LIGHT" => Appearance::Light,
                        _ => Appearance::System,
                    },
                    ..Navigation::default()
                };
                current_legacy.restore_view(&mut nav);
                nav
            }
        };
        let feedback_file = root.join("feedback.json");
        let feedback = match store::read_json(&feedback_file, 128 * 1024) {
            Err(Error::Io(error)) if error.kind() == std::io::ErrorKind::NotFound => {
                serde_json::from_str::<Feedback>(&platform.get("legacy-feedback"))
                    .map_err(Error::from)
                    .and_then(|draft| {
                        store::write_json(&feedback_file, &draft)?;
                        Ok(draft)
                    })
            }
            result => result,
        };
        let vision = serde_json::from_str::<Option<VisionConfig>>(&platform.get("vault-load"));
        let vision_problem = vision.is_err();
        let version_code = platform.get("version-code").parse().unwrap_or(0);
        let (tx, rx) = mpsc::channel();
        let mut store = Store::open(root.clone());
        if let Ok(active) = &mut store {
            let pending = if pending_legacy.exists() {
                store::read_json(&pending_legacy, store::MAX_BYTES)
            } else {
                Ok(serde_json::from_str::<LegacyActivityState>(&legacy_text).unwrap_or_default())
            };
            let migration = pending.and_then(|pending| match pending.draft_date {
                Some(date) if !pending.draft_exercises.is_empty() => active.update(|data| {
                    data.legacy_workout(date, pending.draft_exercises)?;
                    Ok(())
                }),
                _ => Ok(()),
            });
            match migration {
                Ok(()) => {
                    drop(fs::remove_file(&pending_legacy));
                }
                Err(error) => {
                    legacy_error = Some(error.to_string());
                }
            }
        }
        let mut drafts: WorkInProgress =
            store::read_json(&root.join("training-drafts.json"), 256 * 1024).unwrap_or_else(|_| {
                WorkInProgress {
                    training: HashMap::new(),
                    timing: current_legacy.timing(),
                    attempts: HashMap::new(),
                }
            });
        if let Ok(store) = &store {
            let ids: std::collections::BTreeSet<_> = store
                .data
                .records()
                .iter()
                .map(|(_, record)| record.id)
                .collect();
            drafts.attempts.retain(|exercise, id| {
                if ids.contains(id) {
                    drafts.training.remove(exercise);
                    false
                } else {
                    true
                }
            });
        }
        if let Some(id) = drafts.timing.current
            && !store
                .as_ref()
                .is_ok_and(|store| store.data.sessions.iter().any(|session| session.id == id))
        {
            drafts.timing.current = None;
        }
        let mut app = Self {
            store,
            origin: platform.get("origin"),
            version: platform.get("version"),
            platform,
            root,
            cache,
            nav,
            nav_dirty: None,
            scroll_key: String::new(),
            scroll_request: None,
            dialog: None,
            message: legacy_error,
            editor: Editor::default(),
            training: drafts.training,
            attempts: drafts.attempts,
            exercise_icons: HashMap::new(),
            swipe_origin: None,
            editing_sets: Vec::new(),
            timing: drafts.timing,
            timing_draft: Timing::now(),
            weight: String::new(),
            foods: catalog::foods(),
            grams: String::new(),
            portions: "1".into(),
            resting: Default::default(),
            male: true,
            duration: Default::default(),
            intensity: 0,
            feedback,
            sending: false,
            version_code,
            update: None,
            downloaded: None,
            update_busy: false,
            download_progress: None,
            restore: None,
            photo: None,
            photo_texture: None,
            vision: vision.ok().flatten().unwrap_or_default(),
            vision_draft: VisionConfig::default(),
            vision_problem,
            vision_busy: false,
            predictions: Vec::new(),
            tx,
            rx,
        };
        if let Page::Food(name) = app.page()
            && let Some(food) = app.foods.iter().find(|food| food.name == name)
        {
            app.grams = food.grams.to_string();
        }
        app.vision_draft = app.vision.clone();
        app.style(ctx);
        app.check_updates(ctx);
        app
    }

    fn style(&self, ctx: &egui::Context) {
        let dark = match self.nav.appearance {
            Appearance::System => self.platform.get("night") == "true",
            Appearance::Dark => true,
            Appearance::Light => false,
        };
        ctx.set_theme(if dark { Theme::Dark } else { Theme::Light });
        let scale: f32 = self.platform.get("font-scale").parse().unwrap_or(1.0);
        ctx.set_zoom_factor(scale.clamp(0.85, 2.0));
        let mut visuals = if dark {
            egui::Visuals::dark()
        } else {
            egui::Visuals::light()
        };
        visuals.panel_fill = palette(dark).0;
        visuals.window_fill = palette(dark).1;
        visuals.extreme_bg_color = palette(dark).2;
        visuals.override_text_color = Some(if dark {
            Color32::from_rgb(233, 242, 230)
        } else {
            Color32::from_rgb(28, 49, 35)
        });
        visuals.selection.bg_fill = if dark {
            Color32::from_rgb(64, 91, 71)
        } else {
            Color32::from_rgb(198, 224, 200)
        };
        visuals.widgets.inactive.bg_fill = palette(dark).2;
        visuals.widgets.inactive.weak_bg_fill = palette(dark).2;
        visuals.widgets.hovered.weak_bg_fill = visuals.selection.bg_fill;
        visuals.widgets.active.weak_bg_fill = visuals.selection.bg_fill;
        ctx.set_visuals(visuals);
        ctx.style_mut(|style| {
            style.spacing.item_spacing = vec2(8.0, 9.0);
            style.spacing.button_padding = vec2(10.0, 7.0);
        });
        self.platform
            .call("colors", if dark { "dark" } else { "light" }, "");
    }

    fn data(&self) -> &Data {
        &self.store.as_ref().expect("opened store").data
    }

    fn mutate(&mut self, apply: impl FnOnce(&mut Data) -> Result<(), Error>) -> bool {
        let result = self.store.as_mut().expect("opened store").update(apply);
        self.report(result).is_some()
    }

    fn report<T>(&mut self, result: Result<T, Error>) -> Option<T> {
        match result {
            Ok(value) => Some(value),
            Err(error) => {
                self.message = Some(error.to_string());
                None
            }
        }
    }

    fn dirty(&mut self) {
        if self.nav_dirty.is_none() {
            self.nav_dirty = Some(Instant::now());
        }
    }

    fn save_nav(&mut self) {
        if self.nav_dirty.is_some() {
            self.nav_dirty = None;
            if let Err(error) = store::write_json(&self.root.join("navigation.json"), &self.nav) {
                self.message = Some(error.to_string());
            }
        }
    }

    fn save_drafts(&mut self) {
        let drafts = WorkInProgress {
            training: self.training.clone(),
            timing: self.timing.clone(),
            attempts: self.attempts.clone(),
        };
        if let Err(error) = store::write_json(&self.root.join("training-drafts.json"), &drafts) {
            self.message = Some(error.to_string());
        }
    }

    fn gestures(&mut self, ctx: &egui::Context) {
        if self.dialog.is_some() || self.editor.active.is_some() || self.page() != Page::Root {
            self.swipe_origin = None;
            return;
        }
        let area = ctx.content_rect();
        ctx.input(|input| {
            for event in &input.events {
                let egui::Event::Touch { phase, pos, .. } = event else {
                    continue;
                };
                match phase {
                    egui::TouchPhase::Start => {
                        self.swipe_origin = (pos.x > 24.0
                            && pos.x < area.right() - 24.0
                            && pos.y > 170.0
                            && pos.y < area.bottom() - 90.0)
                            .then_some(*pos);
                    }
                    egui::TouchPhase::End => {
                        if let Some(start) = self.swipe_origin.take() {
                            let offset = *pos - start;
                            if offset.x.abs() > 55.0 && offset.x.abs() > 2.0 * offset.y.abs() {
                                let tab = self.nav.tab as usize;
                                let next = if offset.x < 0.0 {
                                    (tab + 1).min(3)
                                } else {
                                    tab.saturating_sub(1)
                                };
                                self.switch(Tab::ALL[next]);
                            }
                        }
                    }
                    egui::TouchPhase::Cancel => self.swipe_origin = None,
                    egui::TouchPhase::Move => {}
                }
            }
        });
    }

    fn page(&self) -> Page {
        self.nav.stacks[self.nav.tab as usize]
            .last()
            .cloned()
            .unwrap_or_default()
    }

    fn open(&mut self, page: Page) {
        self.editor.close(&self.platform);
        if page == Page::Settings(SettingsPage::Vision) {
            self.vision_draft = self.vision.clone();
        }
        self.nav.stacks[self.nav.tab as usize].push(page);
        self.dirty();
    }

    fn switch(&mut self, tab: Tab) {
        if self.nav.tab != tab {
            self.editor.close(&self.platform);
            self.nav.tab = tab;
            self.dirty();
        }
    }

    fn back(&mut self) {
        if self.editor.close(&self.platform) {
            return;
        }
        if self.dialog.is_some() {
            self.dismiss();
        } else if self.nav.stacks[self.nav.tab as usize].pop().is_some() {
            self.dirty();
        } else if self.nav.tab != Tab::Calendar {
            self.switch(Tab::Calendar);
        } else {
            self.save_nav();
            self.platform.get("exit");
        }
    }

    fn poll(&mut self, ctx: &egui::Context) {
        let events = self.platform.get("poll");
        if let Ok(events) = serde_json::from_str::<Vec<Vec<String>>>(&events) {
            for fields in events {
                match fields.as_slice() {
                    [event, id, value] if event == "edit" => self.editor.receive(id, value),
                    [event, id] if event == "ime-closed" => {
                        if self
                            .editor
                            .active
                            .as_ref()
                            .is_some_and(|(_, key)| key == id)
                        {
                            self.editor.active = None;
                        }
                    }
                    [event] if event == "back" => self.back(),
                    [event] if event == "configuration" => self.style(ctx),
                    [event, path] if event == "import" => {
                        self.prepare_restore(PathBuf::from(path), true)
                    }
                    [event, path] if event == "photo" => {
                        self.preview_photo(ctx, PathBuf::from(path))
                    }
                    [event] if event == "export" => self.message = Some("备份已导出".into()),
                    [event, action] if event == "error" => {
                        self.message = Some(
                            match action.as_str() {
                                "drive-unavailable" => "未安装所选云盘应用",
                                "drive-import" => "请选择来自所选云盘的备份文件",
                                "installation-permission" => {
                                    "请允许安装来自此来源的应用，再点一次安装"
                                }
                                "photo" => "无法打开相机或读取照片",
                                _ => "无法完成操作，请检查应用和文件权限",
                            }
                            .into(),
                        );
                    }
                    _ => {}
                }
            }
        }
        while let Ok(event) = self.rx.try_recv() {
            self.receive(event);
        }
    }

    fn header(&mut self, ui: &mut Ui, page: &Page) {
        ui.horizontal(|ui| {
            if *page != Page::Root && ui.button("‹ 返回").clicked() {
                self.back();
            }
            let title = match page {
                Page::Root => self.nav.tab.title().to_owned(),
                Page::WeightHistory => "体重趋势".into(),
                Page::Session(_) => "训练详情".into(),
                Page::Exercise(exercise) => exercise.info().label.into(),
                Page::Food(name) => name.clone(),
                Page::EnergyTool(None) => "基础代谢".into(),
                Page::EnergyTool(Some(index)) => catalog::ACTIVITIES
                    .get(*index)
                    .map_or("运动", |entry| entry.label)
                    .into(),
                Page::Settings(subpage) => subpage.label().into(),
            };
            ui.add(egui::Label::new(RichText::new(title).size(28.0).strong()).truncate());
            if self.nav.tab == Tab::Fitness && *page == Page::Root {
                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                    if ui.button("计时").clicked() {
                        self.open_timing(None);
                    }
                });
            }
        });
    }

    fn dock(&mut self, ui: &mut Ui) {
        let size = ((ui.available_width() - 3.0 * ui.spacing().item_spacing.x) / 4.0).max(1.0);
        ui.horizontal(|ui| {
            for (index, tab) in Tab::ALL.into_iter().enumerate() {
                let icon = ["▦", "◇", "◉", "⚙"][index];
                let (tile, hit) = ui.allocate_exact_size(vec2(size, 46.0), Sense::click());
                let fill = if self.nav.tab == tab || hit.hovered() {
                    ui.visuals().selection.bg_fill
                } else {
                    ui.visuals().widgets.inactive.weak_bg_fill
                };
                let painter = ui.painter_at(tile);
                let caption = egui::FontId::proportional(((size - 5.0) / 2.0).clamp(8.0, 14.0));
                let color = ui.visuals().text_color();
                painter.rect_filled(tile, CornerRadius::same(12), fill);
                painter.text(
                    pos2(tile.center().x, tile.top() + 13.0),
                    egui::Align2::CENTER_CENTER,
                    icon,
                    egui::FontId::proportional(14.0),
                    color,
                );
                painter.text(
                    pos2(tile.center().x, tile.top() + 31.0),
                    egui::Align2::CENTER_CENTER,
                    tab.title(),
                    caption,
                    color,
                );
                hit.widget_info(|| {
                    egui::WidgetInfo::selected(
                        egui::WidgetType::SelectableLabel,
                        true,
                        self.nav.tab == tab,
                        tab.title(),
                    )
                });
                if hit.clicked() {
                    self.switch(tab);
                }
            }
        });
    }

    fn body(&mut self, ui: &mut Ui, page: Page) {
        match page {
            Page::Root => match self.nav.tab {
                Tab::Calendar => self.calendar(ui),
                Tab::Fitness => self.fitness(ui),
                Tab::Energy => self.energy(ui),
                Tab::Settings => self.settings(ui),
            },
            Page::WeightHistory => self.weight_history(ui),
            Page::Session(id) => self.session(ui, id),
            Page::Exercise(exercise) => self.exercise_history(ui, exercise),
            Page::Food(name) => self.food_detail(ui, &name),
            Page::EnergyTool(index) => self.energy_tool(ui, index),
            Page::Settings(page) => self.settings_page(ui, page),
        }
    }

    fn scroll(&mut self, ui: &mut Ui, page: Page) {
        let base = self.nav.tab == Tab::Energy && page == Page::Root;
        if base {
            self.energy_filters(ui);
        } else if self.nav.tab == Tab::Fitness && page == Page::Root {
            self.fitness_sections(ui);
        }
        let key = format!(
            "{:?}/{page:?}/{}",
            self.nav.tab,
            match (self.nav.tab, &page) {
                (Tab::Fitness, Page::Root) =>
                    format!("{:?}/{}", self.nav.fitness, self.nav.exercise_filter),
                (Tab::Energy, Page::Root) => self.nav.food_filter.clone(),
                _ => String::new(),
            }
        );
        let mut scroll = ScrollArea::vertical()
            .id_salt(&key)
            .auto_shrink([false, false]);
        if self.scroll_key != key {
            let offset = self.nav.scroll.get(&key).copied().unwrap_or_default();
            scroll = scroll.vertical_scroll_offset(offset);
            self.scroll_key = key.clone();
        }
        if let Some(last) = self.scroll_request.take() {
            scroll = scroll.vertical_scroll_offset(if last { 1_000_000.0 } else { 0.0 });
        }
        if base {
            scroll = scroll.max_height((ui.available_height() - 42.0).max(42.0));
        }
        let reply = scroll.show(ui, |ui| self.body(ui, page));
        let offset = reply.state.offset.y;
        if self
            .nav
            .scroll
            .get(&key)
            .is_none_or(|previous| (offset - previous).abs() >= 1.0)
        {
            self.nav.scroll.insert(key, offset);
            self.dirty();
        }
        if base {
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                if ui.button("至底 ↓").clicked() {
                    self.scroll_request = Some(true);
                }
                if ui.button("至顶 ↑").clicked() {
                    self.scroll_request = Some(false);
                }
            });
        }
    }
}

impl eframe::App for Fittee {
    fn raw_input_hook(&mut self, _ctx: &egui::Context, input: &mut egui::RawInput) {
        let Some((_, token)) = &self.editor.active else {
            return;
        };
        input.events.retain(|event| match event {
            egui::Event::Text(text) | egui::Event::Paste(text) => {
                self.platform.call("editor-insert", token, text);
                false
            }
            egui::Event::Key {
                key: egui::Key::Backspace,
                pressed: true,
                ..
            } => {
                self.platform.call("editor-delete", token, "");
                false
            }
            _ => true,
        });
    }

    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll(ctx);
        self.gestures(ctx);
        let physical: Insets =
            serde_json::from_str(&self.platform.get("insets")).unwrap_or_default();
        let [top, bottom, left, right] = physical.for_surface(ctx);
        if ctx.input(|input| {
            input.events.iter().any(|event| {
                matches!(
                    event,
                    egui::Event::Key {
                        key: egui::Key::Escape | egui::Key::BrowserBack,
                        pressed: true,
                        repeat: false,
                        ..
                    }
                )
            })
        }) {
            self.back();
        }
        if let Some(start) = self.nav_dirty {
            if start.elapsed() >= Duration::from_millis(350) {
                self.save_nav();
            } else {
                ctx.request_repaint_after(Duration::from_millis(350));
            }
        }
        let page = self.page();
        let dark = ctx.style().visuals.dark_mode;
        let (background, surface, _) = palette(dark);
        egui::TopBottomPanel::bottom("tabs")
            .frame(Frame::new().fill(surface).inner_margin(Margin {
                left: 7 + left.min(45.0) as i8,
                right: 7 + right.min(45.0) as i8,
                top: 6,
                bottom: 6,
            }))
            .show(ctx, |ui| {
                self.dock(ui);
                ui.add_space(bottom);
            });
        egui::CentralPanel::default()
            .frame(Frame::new().fill(background).inner_margin(Margin {
                left: 13 + left.min(45.0) as i8,
                right: 13 + right.min(45.0) as i8,
                top: 8,
                bottom: 8,
            }))
            .show(ctx, |ui| {
                paint_glass(ui, dark);
                ui.add_space(top);
                self.header(ui, &page);
                if let Some(message) = self.message.clone() {
                    ui.horizontal(|ui| {
                        if ui.button("×").clicked() {
                            self.message = None;
                        }
                        ui.label(message);
                    });
                }
                ui.separator();
                if let Err(error) = &self.store {
                    ui.label(error.to_string());
                    if ui.button("重试").clicked() {
                        self.store = Store::open(self.root.clone());
                    }
                    return;
                }
                self.scroll(ui, page);
            });
        if let Some(dialog) = self.dialog.clone() {
            self.show_dialog(ctx, dialog, top, bottom);
        }
    }

    fn on_exit(&mut self) {
        self.save_nav();
    }
}

fn palette(dark: bool) -> (Color32, Color32, Color32) {
    if dark {
        (
            Color32::from_rgb(14, 21, 17),
            Color32::from_rgb(25, 40, 31),
            Color32::from_rgb(37, 55, 44),
        )
    } else {
        (
            Color32::from_rgb(242, 244, 237),
            Color32::from_rgb(250, 252, 245),
            Color32::from_rgb(231, 239, 226),
        )
    }
}

fn paint_glass(ui: &Ui, dark: bool) {
    let rect = ui.max_rect();
    let painter = ui.painter();
    let colors = if dark {
        [(76, 131, 110), (87, 115, 81)]
    } else {
        [(148, 189, 163), (202, 210, 153)]
    };
    for (index, (red, green, blue)) in colors.into_iter().enumerate() {
        let index = index as f32;
        let center = pos2(
            rect.left() + rect.width() * (0.82 - 0.75 * index),
            rect.top() + 36.0 + index * 222.0,
        );
        for step in 0..16 {
            let radius = (16 - step) as f32 * 11.0;
            painter.circle_filled(
                center,
                radius,
                Color32::from_rgba_unmultiplied(red, green, blue, 3),
            );
        }
    }
}

fn card<R>(ui: &mut Ui, contents: impl FnOnce(&mut Ui) -> R) -> egui::InnerResponse<R> {
    let dark = ui.visuals().dark_mode;
    let fill = if dark {
        Color32::from_rgba_unmultiplied(28, 47, 36, 225)
    } else {
        Color32::from_rgba_unmultiplied(255, 255, 249, 220)
    };
    let border = if dark {
        Color32::from_rgb(63, 88, 71)
    } else {
        Color32::from_rgb(218, 232, 218)
    };
    Frame::new()
        .fill(fill)
        .stroke(Stroke::new(1.0_f32, border))
        .corner_radius(CornerRadius::same(18))
        .inner_margin(Margin::same(12))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            contents(ui)
        })
}

fn title(ui: &mut Ui, text: impl Into<String>) {
    ui.label(RichText::new(text.into()).size(18.0).strong());
}

fn toggle<T: Ord + Clone>(values: &mut std::collections::BTreeSet<T>, value: T) {
    if !values.remove(&value) {
        values.insert(value);
    }
}
