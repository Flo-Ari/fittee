use super::*;
use base64::{Engine, engine::general_purpose::STANDARD};
use chrono::{NaiveTime, Timelike};

use crate::training::{self, EXERCISES, Part, Record, Session, Set};

impl Timing {
    pub(super) fn now() -> Self {
        let now = Local::now();
        Self {
            date: now.date_naive().to_string(),
            start: now.format("%H:%M").to_string(),
            end: now.format("%H:%M").to_string(),
            current: None,
        }
    }

    fn open(session: &Session) -> Self {
        let now = Local::now().time();
        Self {
            date: session.date.to_string(),
            start: session.start.unwrap_or(now).format("%H:%M").to_string(),
            end: session.end.unwrap_or(now).format("%H:%M").to_string(),
            current: Some(session.id),
        }
    }

    fn parse(&self) -> Result<(NaiveDate, NaiveTime, NaiveTime), Error> {
        let date = NaiveDate::parse_from_str(&self.date, "%Y-%m-%d")
            .ok()
            .filter(|date| ("1900-01-01"..="9999-12-31").contains(&date.to_string().as_str()));
        let start = NaiveTime::parse_from_str(&self.start, "%H:%M").ok();
        let end = NaiveTime::parse_from_str(&self.end, "%H:%M").ok();
        match (date, start, end) {
            (Some(date), Some(start), Some(end)) => Ok((date, start, end)),
            _ => Err(Error::Invalid("日期或时间无效，请使用 YYYY-MM-DD 和 HH:MM")),
        }
    }
}

impl DraftRow {
    fn from_set(set: &Set) -> Self {
        match set {
            Set::Work { kg, reps } => Self {
                primary: kg.to_string(),
                secondary: reps.to_string(),
                ..Self::default()
            },
            Set::Timed { seconds } => Self {
                primary: seconds.to_string(),
                ..Self::default()
            },
            Set::Incline {
                grade,
                speed,
                seconds,
            } => Self {
                primary: seconds.to_string(),
                grade: grade.to_string(),
                speed: speed.to_string(),
                ..Self::default()
            },
        }
    }

    fn default_for(kind: Kind) -> Self {
        Self {
            primary: if kind == Kind::Bodyweight {
                "0".into()
            } else {
                String::new()
            },
            ..Self::default()
        }
    }

    fn parse(&self, kind: Kind) -> Result<Set, Error> {
        let decimal = |text: &str| {
            text.trim()
                .replace('。', ".")
                .replace('，', ".")
                .parse::<f64>()
        };
        let integer = |text: &str| text.trim().parse::<u32>();
        let problem = || Error::Invalid("请为每个正式组填写有效的重量、次数或时长");
        let set = match kind {
            Kind::Weight | Kind::Bodyweight => Set::Work {
                kg: decimal(&self.primary).map_err(|_| problem())?,
                reps: integer(&self.secondary).map_err(|_| problem())?,
            },
            Kind::Hold | Kind::Elliptical => Set::Timed {
                seconds: integer(&self.primary).map_err(|_| problem())?,
            },
            Kind::Incline => Set::Incline {
                grade: decimal(&self.grade).map_err(|_| problem())?,
                speed: decimal(&self.speed).map_err(|_| problem())?,
                seconds: integer(&self.primary).map_err(|_| problem())?,
            },
        };
        if set.valid(kind) {
            Ok(set)
        } else {
            Err(problem())
        }
    }
}

impl Fittee {
    fn exercise_texture(
        &mut self,
        ctx: &egui::Context,
        exercise: Exercise,
    ) -> Option<egui::TextureHandle> {
        self.exercise_icons
            .entry(exercise)
            .or_insert_with(|| {
                let id = exercise.info().id.to_ascii_lowercase();
                let data = STANDARD
                    .decode(self.platform.call("exercise-art", &id, ""))
                    .ok()?;
                if data.len() != 64 * 64 * 4 {
                    return None;
                }
                let image = egui::ColorImage::from_rgba_unmultiplied([64, 64], &data);
                Some(ctx.load_texture(id, image, egui::TextureOptions::LINEAR))
            })
            .clone()
    }

    fn exercise_icon(&mut self, ui: &mut Ui, exercise: Exercise) {
        if let Some(texture) = self.exercise_texture(ui.ctx(), exercise) {
            ui.add(
                egui::Image::new(&texture)
                    .fit_to_exact_size(vec2(34.0, 34.0))
                    .tint(ui.visuals().text_color()),
            );
        }
    }

    pub(super) fn fitness_sections(&mut self, ui: &mut Ui) {
        ui.horizontal_wrapped(|ui| {
            for (section, name) in [
                (FitnessSection::Train, "训练"),
                (FitnessSection::Records, "记录"),
                (FitnessSection::Analysis, "分析"),
            ] {
                if ui
                    .selectable_label(self.nav.fitness == section, name)
                    .clicked()
                {
                    self.nav.fitness = section;
                    self.dirty();
                }
            }
        });
    }

    pub(super) fn fitness(&mut self, ui: &mut Ui) {
        match self.nav.fitness {
            FitnessSection::Train => self.exercise_library(ui),
            FitnessSection::Records => self.record_list(ui),
            FitnessSection::Analysis => self.training_analysis(ui),
        }
    }

    fn exercise_library(&mut self, ui: &mut Ui) {
        if let Ok((date, start, end)) = self.timing.parse() {
            ui.label(format!(
                "{date}　{}–{}{}",
                start.format("%H:%M"),
                end.format("%H:%M"),
                if end < start { "（次日）" } else { "" }
            ));
        }
        ui.horizontal_wrapped(|ui| {
            for label in ["全部", "收藏"].into_iter().chain(
                Part::ALL
                    .into_iter()
                    .filter(|p| *p != Part::Arms)
                    .map(Part::label),
            ) {
                if ui
                    .selectable_label(self.nav.exercise_filter == label, label)
                    .clicked()
                {
                    self.nav.exercise_filter = label.into();
                    self.dirty();
                }
            }
        });
        let favorites = self.data().favorites.exercises.clone();
        let filter = self.nav.exercise_filter.clone();
        let exercises: Vec<_> = EXERCISES
            .iter()
            .filter(|exercise| {
                !exercise.legacy
                    && match filter.as_str() {
                        "全部" => true,
                        "收藏" => favorites.contains(&exercise.exercise),
                        label => exercise.parts.iter().any(|part| part.label() == label),
                    }
            })
            .collect();
        if exercises.is_empty() {
            ui.weak("此筛选下暂无动作");
            return;
        }
        let available = ui.available_width();
        let columns = if available >= 330.0 {
            3
        } else if available >= 205.0 {
            2
        } else {
            1
        };
        let spacing = ui.spacing().item_spacing.x;
        let width = (available - spacing * (columns - 1) as f32) / columns as f32;
        for row in exercises.chunks(columns) {
            ui.horizontal(|ui| {
                for exercise in row {
                    let (tile, hit) = ui.allocate_exact_size(vec2(width, 130.0), Sense::click());
                    let visuals = ui.visuals();
                    let color = visuals.text_color();
                    let surface = if hit.hovered() {
                        visuals.selection.bg_fill
                    } else {
                        visuals.window_fill()
                    };
                    let artist = ui.painter_at(tile);
                    artist.rect_filled(tile, CornerRadius::same(18), surface);
                    let well = egui::Rect::from_min_max(
                        tile.min + vec2(7.0, 7.0),
                        pos2(tile.right() - 7.0, tile.top() + 56.0),
                    );
                    artist.rect_filled(
                        well,
                        CornerRadius::same(11),
                        visuals.widgets.inactive.weak_bg_fill,
                    );
                    if let Some(texture) = self.exercise_texture(ui.ctx(), exercise.exercise) {
                        artist.image(
                            texture.id(),
                            egui::Rect::from_center_size(well.center(), vec2(34.0, 34.0)),
                            egui::Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0)),
                            color,
                        );
                    }
                    if favorites.contains(&exercise.exercise) {
                        artist.text(
                            pos2(well.right() - 9.0, well.top() + 8.0),
                            egui::Align2::CENTER_CENTER,
                            "★",
                            egui::FontId::proportional(11.0),
                            color,
                        );
                    }
                    let name = artist.layout(
                        exercise.label.into(),
                        egui::FontId::proportional(14.0),
                        color,
                        width - 12.0,
                    );
                    artist.galley(
                        pos2(tile.center().x - name.size().x / 2.0, tile.top() + 62.0),
                        name,
                        color,
                    );
                    artist.text(
                        pos2(tile.center().x, tile.top() + 110.0),
                        egui::Align2::CENTER_CENTER,
                        exercise
                            .parts
                            .iter()
                            .map(|part| part.label())
                            .collect::<Vec<_>>()
                            .join("、"),
                        egui::FontId::proportional(11.0),
                        visuals.weak_text_color(),
                    );
                    hit.widget_info(|| {
                        egui::WidgetInfo::labeled(egui::WidgetType::Button, true, exercise.label)
                    });
                    if hit.clicked() {
                        self.dialog = Some(Dialog::Training(exercise.exercise, None));
                    }
                }
            });
        }
    }

    fn record_list(&mut self, ui: &mut Ui) {
        let records: Vec<_> = self
            .data()
            .records()
            .into_iter()
            .rev()
            .map(|(session, record)| {
                (
                    session.id,
                    session.date,
                    session.time_label(),
                    record.clone(),
                )
            })
            .collect();
        if records.is_empty() {
            ui.weak("还没有已保存的训练记录");
        }
        for (session, date, time, record) in records {
            self.record_card(ui, session, date, &time, &record);
        }
    }

    fn record_card(
        &mut self,
        ui: &mut Ui,
        session: Uuid,
        date: NaiveDate,
        time: &str,
        record: &Record,
    ) {
        ui.push_id(record.id, |ui| {
            card(ui, |ui| {
                ui.horizontal(|ui| {
                    self.exercise_icon(ui, record.exercise);
                    title(ui, record.exercise.info().label);
                });
                ui.weak(format!("{date}　{time}"));
                for (index, set) in record.sets.iter().enumerate() {
                    ui.label(format!("第 {} 组　{}", index + 1, set.label()));
                }
                ui.horizontal_wrapped(|ui| {
                    if self.page() != Page::Session(session) && ui.button("训练详情").clicked()
                    {
                        self.open(Page::Session(session));
                    }
                    if ui.button("编辑").clicked() {
                        self.editing_sets = record.sets.iter().map(DraftRow::from_set).collect();
                        self.dialog = Some(Dialog::Training(record.exercise, Some(record.id)));
                    }
                    if ui.button("删除").clicked() {
                        self.dialog = Some(Dialog::Delete(record.id));
                    }
                });
            });
        });
    }

    pub(super) fn session(&mut self, ui: &mut Ui, id: Uuid) {
        let Some(session) = self
            .data()
            .sessions
            .iter()
            .find(|session| session.id == id)
            .cloned()
        else {
            ui.weak("这次训练已删除");
            return;
        };
        ui.label(format!("{}　{}", session.date, session.time_label()));
        ui.horizontal_wrapped(|ui| {
            if ui.button("修改日期和时间").clicked() {
                self.open_timing(Some(id));
            }
            if ui.button("继续录入该次训练").clicked() {
                self.timing = Timing::open(&session);
                self.save_drafts();
                self.switch(Tab::Fitness);
                self.nav.stacks[Tab::Fitness as usize].clear();
                self.nav.fitness = FitnessSection::Train;
                self.dirty();
            }
        });
        for record in &session.exercises {
            self.record_card(ui, session.id, session.date, &session.time_label(), record);
        }
    }

    fn training_analysis(&mut self, ui: &mut Ui) {
        let exercises: std::collections::BTreeSet<_> = self
            .data()
            .records()
            .into_iter()
            .map(|(_, record)| record.exercise)
            .collect();
        if exercises.is_empty() {
            ui.weak("保存训练后，这里会显示训练趋势");
        }
        for exercise in exercises {
            card(ui, |ui| {
                if ui
                    .button(RichText::new(exercise.info().label).size(17.0).strong())
                    .clicked()
                {
                    self.open(Page::Exercise(exercise));
                }
                self.exercise_charts(ui, exercise);
            });
        }
    }

    pub(super) fn exercise_history(&mut self, ui: &mut Ui, exercise: Exercise) {
        card(ui, |ui| self.exercise_charts(ui, exercise));
        let history: Vec<_> = self
            .data()
            .records()
            .into_iter()
            .rev()
            .filter(|(_, record)| record.exercise == exercise)
            .map(|(session, record)| {
                (
                    session.id,
                    session.date,
                    session.time_label(),
                    record.clone(),
                )
            })
            .collect();
        if history.is_empty() {
            ui.weak("还没有这个动作的训练记录");
        }
        for (session, date, time, record) in history {
            self.record_card(ui, session, date, &time, &record);
        }
    }

    fn exercise_charts(&self, ui: &mut Ui, exercise: Exercise) {
        let records: Vec<_> = self
            .data()
            .records()
            .into_iter()
            .filter(|(_, record)| record.exercise == exercise)
            .collect();
        if records.is_empty() {
            return;
        }
        match exercise.info().kind {
            Kind::Weight | Kind::Bodyweight => {
                let values = records
                    .iter()
                    .filter_map(|(session, record)| {
                        record
                            .best_work(true)
                            .map(|(kg, reps)| (session.date, kg, format!("{kg} kg × {reps}")))
                    })
                    .collect::<Vec<_>>();
                if !values.is_empty() {
                    chart(ui, "最重正式组", &values);
                }
                if exercise.info().kind == Kind::Bodyweight {
                    let values = records
                        .iter()
                        .filter_map(|(session, record)| {
                            record.best_work(false).map(|(_, reps)| {
                                (session.date, f64::from(reps), format!("{reps} 次"))
                            })
                        })
                        .collect::<Vec<_>>();
                    if !values.is_empty() {
                        chart(ui, "无负重最多次数", &values);
                    }
                }
            }
            Kind::Hold | Kind::Elliptical => {
                let values = records
                    .iter()
                    .filter_map(|(session, record)| {
                        record.longest().map(|seconds| {
                            (
                                session.date,
                                f64::from(seconds) / 60.0,
                                training::duration(seconds),
                            )
                        })
                    })
                    .collect::<Vec<_>>();
                chart(ui, "单组最长时间", &values);
            }
            Kind::Incline => {
                let mut groups: BTreeMap<(String, String), BTreeMap<(NaiveDate, i64, Uuid), u32>> =
                    BTreeMap::new();
                for (session, record) in records {
                    for set in &record.sets {
                        if let Set::Incline {
                            grade,
                            speed,
                            seconds,
                        } = set
                        {
                            let summary = groups
                                .entry((grade.to_string(), speed.to_string()))
                                .or_default()
                                .entry((session.date, session.saved_at, session.id))
                                .or_default();
                            *summary = (*summary).max(*seconds);
                        }
                    }
                }
                for ((grade, speed), points) in groups {
                    let values = points
                        .into_iter()
                        .map(|((date, _, _), seconds)| {
                            (date, f64::from(seconds) / 60.0, training::duration(seconds))
                        })
                        .collect::<Vec<_>>();
                    chart(ui, &format!("坡度 {grade}% · {speed} km/h"), &values);
                }
            }
        }
    }

    pub(super) fn open_timing(&mut self, id: Option<Uuid>) {
        self.timing_draft = if let Some(session) =
            id.and_then(|id| self.data().sessions.iter().find(|session| session.id == id))
        {
            Timing::open(session)
        } else {
            Timing {
                date: self.timing.date.clone(),
                start: self.timing.start.clone(),
                end: self.timing.end.clone(),
                current: self.timing.current,
            }
        };
        self.dialog = Some(Dialog::Timing(id));
    }

    fn timing_dialog(&mut self, ui: &mut Ui, id: Option<Uuid>) {
        let timing = &mut self.timing_draft;
        for (label, input) in [
            ("开始日期 · YYYY-MM-DD", &mut timing.date),
            ("开始 · HH:MM", &mut timing.start),
            ("结束 · HH:MM", &mut timing.end),
        ] {
            ui.weak(label);
            self.editor
                .field(ui, &self.platform, label, label, input, "text", true);
        }
        if let Ok((_, start, end)) = timing.parse()
            && end < start
        {
            ui.weak("结束时间为次日");
        }
        ui.horizontal_wrapped(|ui| {
            if ui.button("保存时间").clicked() {
                let parsed = self.timing_draft.parse();
                if let Some((date, start, end)) = self.report(parsed) {
                    let saved = self.timing_draft.current.is_none_or(|session_id| {
                        self.mutate(|data| {
                            if let Some(session) = data
                                .sessions
                                .iter_mut()
                                .find(|session| session.id == session_id)
                            {
                                session.date = date;
                                session.start = Some(start);
                                session.end = Some(end);
                            }
                            Ok(())
                        })
                    });
                    if saved {
                        if id.is_none() || id == self.timing.current {
                            self.timing = Timing {
                                date: date.to_string(),
                                start: start.format("%H:%M").to_string(),
                                end: end.format("%H:%M").to_string(),
                                current: self.timing_draft.current,
                            };
                        }
                        self.save_drafts();
                        self.dismiss();
                    }
                }
            }
            if id.is_none() && ui.button("新一次训练").clicked() {
                self.timing = Timing::now();
                self.save_drafts();
                self.dismiss();
            }
        });
    }

    fn training_dialog(&mut self, ui: &mut Ui, exercise: Exercise, record_id: Option<Uuid>) {
        if record_id.is_none() {
            if let Some((session, record)) = self
                .data()
                .records()
                .into_iter()
                .rev()
                .find(|(_, record)| record.exercise == exercise)
            {
                ui.weak(format!(
                    "最近训练　{} · {}",
                    session.date,
                    record
                        .sets
                        .iter()
                        .map(Set::label)
                        .collect::<Vec<_>>()
                        .join(" / ")
                ));
            }
            if ui.button("历史").clicked() {
                self.dismiss();
                self.open(Page::Exercise(exercise));
                return;
            }
        }
        let kind = exercise.info().kind;
        let rows = if record_id.is_some() {
            &mut self.editing_sets
        } else {
            self.training
                .entry(exercise)
                .or_insert_with(|| vec![DraftRow::default_for(kind)])
        };
        let mut remove = None;
        let mut edited = false;
        let count = rows.len();
        for (index, row) in rows.iter_mut().enumerate() {
            ui.push_id(index, |ui| {
                ui.horizontal(|ui| {
                    ui.strong(format!("正式组 {}", index + 1));
                    if count > 1 && ui.button("移除").clicked() {
                        remove = Some(index);
                    }
                });
                let primary = if kind.is_work() {
                    "重量 kg"
                } else {
                    "时间（秒）"
                };
                edited |= self.editor.field(
                    ui,
                    &self.platform,
                    "primary",
                    primary,
                    &mut row.primary,
                    if kind.is_work() { "decimal" } else { "integer" },
                    true,
                );
                if kind.is_work() {
                    edited |= self.editor.field(
                        ui,
                        &self.platform,
                        "secondary",
                        "次数",
                        &mut row.secondary,
                        "integer",
                        true,
                    );
                } else if kind == Kind::Incline {
                    edited |= self.editor.field(
                        ui,
                        &self.platform,
                        "grade",
                        "坡度 %",
                        &mut row.grade,
                        "decimal",
                        true,
                    );
                    edited |= self.editor.field(
                        ui,
                        &self.platform,
                        "speed",
                        "速度 km/h",
                        &mut row.speed,
                        "decimal",
                        true,
                    );
                }
            });
        }
        if let Some(index) = remove {
            self.editor.close(&self.platform);
            rows.remove(index);
            edited = true;
        }
        if ui.button("＋ 添加正式组").clicked() {
            self.editor.close(&self.platform);
            rows.push(DraftRow::default_for(kind));
            edited = true;
        }
        let command = ui.button("保存训练记录").clicked();
        let parsed = command.then(|| {
            rows.iter()
                .map(|row| row.parse(kind))
                .collect::<Result<Vec<_>, _>>()
        });
        let new_record = if record_id.is_none() && (edited || command) {
            let attempt = *self.attempts.entry(exercise).or_insert_with(Uuid::new_v4);
            self.save_drafts();
            Some(attempt)
        } else {
            None
        };
        let favorite = self.data().favorites.exercises.contains(&exercise);
        if !exercise.info().legacy
            && ui
                .button(if favorite {
                    "★ 取消收藏"
                } else {
                    "☆ 收藏动作"
                })
                .clicked()
        {
            self.mutate(|data| {
                toggle(&mut data.favorites.exercises, exercise);
                Ok(())
            });
        }
        if let Some(parsed) = parsed
            && let Some(sets) = self.report(parsed)
        {
            let record = Record {
                id: record_id
                    .or(new_record)
                    .expect("record identity assigned before saving"),
                exercise,
                sets,
            };
            if record_id.is_some() {
                if self.mutate(|data| {
                    let entry = data
                        .sessions
                        .iter_mut()
                        .flat_map(|session| &mut session.exercises)
                        .find(|entry| entry.id == record.id)
                        .ok_or(Error::Invalid("记录已删除"))?;
                    *entry = record;
                    Ok(())
                }) {
                    self.message = None;
                    self.dismiss();
                }
                return;
            }
            let timing = self.timing.parse();
            if let Some((date, start, end)) = self.report(timing) {
                let id = self.timing.current.unwrap_or_else(Uuid::new_v4);
                let time = Local::now()
                    .time()
                    .with_second(0)
                    .and_then(|time| time.with_nanosecond(0))
                    .unwrap_or(end);
                let end = if self.timing.current.is_none()
                    && start == end
                    && date == Local::now().date_naive()
                {
                    time
                } else {
                    end
                };
                if self.mutate(move |data| {
                    if let Some(session) = data.sessions.iter_mut().find(|session| session.id == id)
                    {
                        session.exercises.push(record);
                    } else {
                        data.sessions.push(Session {
                            id,
                            date,
                            start: Some(start),
                            end: Some(end),
                            saved_at: Local::now().timestamp_millis(),
                            exercises: vec![record],
                        });
                    }
                    Ok(())
                }) {
                    self.timing.current = Some(id);
                    self.timing.end = end.format("%H:%M").to_string();
                    self.training.remove(&exercise);
                    self.attempts.remove(&exercise);
                    self.message = None;
                    self.save_drafts();
                    self.dismiss();
                }
            }
        }
    }

    pub(super) fn dismiss(&mut self) {
        self.editor.close(&self.platform);
        if matches!(self.dialog, Some(Dialog::Photo)) && !self.vision_busy {
            if let Some(photo) = self.photo.take() {
                drop(fs::remove_file(photo));
            }
            self.photo_texture = None;
        }
        self.dialog = None;
    }

    pub(super) fn show_dialog(
        &mut self,
        ctx: &egui::Context,
        dialog: Dialog,
        top: f32,
        bottom: f32,
    ) {
        let id = Id::new("fittee-dialog");
        let mut modal = egui::Modal::new(id);
        if self.editor.active.is_some() {
            modal = modal.area(
                egui::Modal::default_area(id)
                    .anchor(egui::Align2::CENTER_TOP, vec2(0.0, top + 10.0)),
            );
        }
        let visible = (ctx.content_rect().height() - top - bottom - 26.0).max(60.0);
        let modal = modal.show(ctx, |ui| {
            ui.set_width((ctx.content_rect().width() - 34.0).clamp(100.0, 460.0));
            ui.set_max_height(visible);
            ScrollArea::vertical()
                .id_salt("dialog-scroll")
                .max_height(visible.min(ctx.content_rect().height() * 0.72))
                .show(ui, |ui| {
                    title(
                        ui,
                        match &dialog {
                            Dialog::Timing(_) => "训练计时",
                            Dialog::Training(exercise, _) => exercise.info().label,
                            Dialog::Weight => "编辑体重",
                            Dialog::Delete(_) => "删除训练记录？",
                            Dialog::Import => "恢复备份",
                            Dialog::Photo => "确认发送照片",
                            Dialog::ClearVision => "清除视觉配置？",
                            Dialog::Cloud(name, _, _) => name,
                        },
                    );
                    match dialog {
                        Dialog::Timing(id) => self.timing_dialog(ui, id),
                        Dialog::Training(exercise, id) => self.training_dialog(ui, exercise, id),
                        Dialog::Weight => self.weight_dialog(ui),
                        Dialog::Delete(id) => {
                            ui.label("删除后会更新日历和训练分析。");
                            if ui.button("删除").clicked()
                                && self.mutate(|data| {
                                    data.delete_record(id);
                                    Ok(())
                                })
                            {
                                if self.timing.current.is_some_and(|id| {
                                    !self.data().sessions.iter().any(|session| session.id == id)
                                }) {
                                    self.timing.current = None;
                                }
                                self.dismiss();
                            }
                        }
                        Dialog::Import => self.restore_dialog(ui),
                        Dialog::Photo => self.photo_dialog(ui),
                        Dialog::ClearVision => self.clear_vision_dialog(ui),
                        Dialog::Cloud(name, package, download) => {
                            self.cloud_dialog(ui, name, package, download)
                        }
                    }
                    if let Some(message) = &self.message {
                        ui.weak(message);
                    }
                    if ui.button("取消").clicked() {
                        self.dismiss();
                    }
                });
        });
        if modal.should_close() {
            self.dismiss();
        }
    }
}

pub(super) fn chart(ui: &mut Ui, label: &str, points: &[(NaiveDate, f64, String)]) {
    if points.is_empty() {
        return;
    }
    ui.strong(label);
    let width = ui.available_width();
    let (frame, _) = ui.allocate_exact_size(vec2(width, 118.0), Sense::hover());
    let painter = ui.painter_at(frame);
    let bounds = frame.shrink2(vec2(18.0, 20.0));
    let minimum = points
        .iter()
        .map(|(_, number, _)| *number)
        .reduce(f64::min)
        .unwrap_or(0.0);
    let maximum = points
        .iter()
        .map(|(_, number, _)| *number)
        .reduce(f64::max)
        .unwrap_or(0.0);
    let spread = maximum - minimum;
    let color = if ui.visuals().dark_mode {
        Color32::from_rgb(172, 221, 180)
    } else {
        Color32::from_rgb(65, 110, 79)
    };
    for row in 0..=3 {
        let y = bounds.top() + bounds.height() * row as f32 / 3.0;
        painter.line_segment(
            [pos2(bounds.left(), y), pos2(bounds.right(), y)],
            Stroke::new(0.5_f32, color.gamma_multiply(0.25)),
        );
    }
    let first = points[0].0;
    let last = points.last().expect("points").0;
    let days = (last - first).num_days();
    let positions = points
        .iter()
        .enumerate()
        .map(|(index, (date, value, _))| {
            let x = if points.len() == 1 {
                0.5
            } else if days == 0 {
                index as f32 / (points.len() - 1) as f32
            } else {
                (*date - first).num_days() as f32 / days as f32
            };
            let y = if spread == 0.0 {
                0.5
            } else {
                ((*value - minimum) / spread) as f32
            };
            pos2(
                bounds.left() + bounds.width() * x,
                bounds.bottom() - 6.0 - (bounds.height() - 12.0) * y,
            )
        })
        .collect::<Vec<_>>();
    for pair in positions.windows(2) {
        painter.line_segment([pair[0], pair[1]], Stroke::new(2.0_f32, color));
    }
    for position in positions {
        painter.circle_filled(position, 3.5, color);
    }
    let last = points.last().expect("points");
    ui.weak(format!(
        "最新 {} · {}　最低 {minimum:.1}　最高 {maximum:.1}",
        last.0, last.2
    ));
}
