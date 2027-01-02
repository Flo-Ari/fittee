use super::*;
use chrono::{Datelike, Duration as Days};

use crate::{store::Day, training::Part};

use super::fitness::chart;

impl Fittee {
    pub(super) fn calendar(&mut self, ui: &mut Ui) {
        let month = self.nav.month.with_day(1).expect("calendar month");
        let monday = self.data().preferences.monday_first;
        let offset = if monday {
            month.weekday().num_days_from_monday()
        } else {
            month.weekday().num_days_from_sunday()
        };
        let first = month - Days::days(i64::from(offset));
        let width = ((ui.available_width() - 24.0) / 7.0).max(17.0);
        card(ui, |ui| {
            ui.horizontal_wrapped(|ui| {
                if ui.button("‹").on_hover_text("上个月").clicked() {
                    self.nav.month = month
                        .checked_sub_months(chrono::Months::new(1))
                        .unwrap_or(month);
                    self.dirty();
                }
                title(ui, month.format("%Y年%m月").to_string());
                if ui.button("›").on_hover_text("下个月").clicked() {
                    self.nav.month = month
                        .checked_add_months(chrono::Months::new(1))
                        .unwrap_or(month);
                    self.dirty();
                }
                if ui.button("今天").clicked() {
                    self.nav.day = Local::now().date_naive();
                    self.nav.month = self.nav.day;
                    self.dirty();
                }
            });
            let width = width.min((ui.available_width() - 12.0) / 7.0).max(15.0);
            ui.scope(|ui| {
                ui.spacing_mut().item_spacing.x = 2.0;
                let labels = ["日", "一", "二", "三", "四", "五", "六"];
                ui.horizontal(|ui| {
                    for column in 0..7 {
                        let label = labels[(column + usize::from(monday)) % 7];
                        ui.add_sized([width, 20.0], egui::Label::new(label));
                    }
                });
                for row in 0..6 {
                    ui.horizontal(|ui| {
                        for column in 0..7 {
                            let date = first + Days::days(row * 7 + column);
                            let weight = self.data().days.get(&date).and_then(|day| day.weight_kg);
                            let marks = self.data().parts(date);
                            let indicator = match (weight, marks.is_empty()) {
                                (Some(_), false) => "••",
                                (Some(_), true) | (None, false) => "•",
                                (None, true) => "",
                            };
                            let (cell, hit) =
                                ui.allocate_exact_size(vec2(width, 42.0), Sense::click());
                            let current = date == self.nav.day;
                            let visuals = ui.visuals();
                            let fill = if current || hit.hovered() {
                                visuals.selection.bg_fill
                            } else {
                                visuals.widgets.inactive.weak_bg_fill
                            };
                            let text = if date.month() == month.month() {
                                visuals.text_color()
                            } else {
                                visuals.weak_text_color()
                            };
                            let painter = ui.painter_at(cell);
                            painter.rect_filled(cell, CornerRadius::same(7), fill);
                            painter.text(
                                pos2(cell.center().x, cell.top() + 13.0),
                                egui::Align2::CENTER_CENTER,
                                date.day(),
                                egui::FontId::proportional(12.0),
                                text,
                            );
                            painter.text(
                                pos2(cell.center().x, cell.top() + 29.0),
                                egui::Align2::CENTER_CENTER,
                                indicator,
                                egui::FontId::proportional(11.0),
                                text,
                            );
                            hit.widget_info(|| {
                                egui::WidgetInfo::selected(
                                    egui::WidgetType::SelectableLabel,
                                    true,
                                    current,
                                    date.to_string(),
                                )
                            });
                            if hit.clicked() {
                                self.nav.day = date;
                                self.nav.month = date;
                                self.dirty();
                            }
                        }
                    });
                }
            });
        });
        let date = self.nav.day;
        let day = self.data().days.get(&date).cloned().unwrap_or_default();
        card(ui, |ui| {
            title(ui, date.format("%Y年%m月%d日").to_string());
            ui.horizontal_wrapped(|ui| {
                ui.label(
                    day.weight_kg
                        .map_or("未记录体重".into(), |weight| format!("{weight} kg")),
                );
                if ui.button("编辑体重").clicked() {
                    self.weight = day
                        .weight_kg
                        .map_or(String::new(), |weight| weight.to_string());
                    self.dialog = Some(Dialog::Weight);
                }
                if ui.button("体重趋势").clicked() {
                    self.open(Page::WeightHistory);
                }
            });
            ui.strong("训练部位");
            let mut parts = self.data().parts(date);
            let mut updated = false;
            ui.horizontal_wrapped(|ui| {
                for part in Part::ALL {
                    if part == Part::Arms && !parts.contains(&part) {
                        continue;
                    }
                    let mut selected = parts.contains(&part);
                    if ui.checkbox(&mut selected, part.label()).changed() {
                        toggle(&mut parts, part);
                        updated = true;
                    }
                }
            });
            if updated {
                self.mutate(|data| {
                    data.set_day(
                        date,
                        Day {
                            parts,
                            manual_parts: true,
                            ..day.clone()
                        },
                    )
                });
            }
            if day.manual_parts && ui.button("恢复自动").clicked() {
                self.mutate(|data| {
                    data.set_day(
                        date,
                        Day {
                            weight_kg: day.weight_kg,
                            ..Day::default()
                        },
                    )
                });
            }
        });
        let mut sessions: Vec<_> = self
            .data()
            .sessions
            .iter()
            .filter(|session| session.date == date)
            .map(|session| {
                (
                    session.id,
                    session.time_label(),
                    session
                        .exercises
                        .iter()
                        .map(|record| record.exercise.info().label)
                        .collect::<Vec<_>>()
                        .join("、"),
                )
            })
            .collect();
        sessions.reverse();
        if !sessions.is_empty() {
            title(ui, "当日训练");
            for (id, time, exercises) in sessions {
                card(ui, |ui| {
                    if ui.button(time).clicked() {
                        self.open(Page::Session(id));
                    }
                    ui.label(exercises);
                });
            }
        }
    }

    pub(super) fn weight_dialog(&mut self, ui: &mut Ui) {
        self.editor.field(
            ui,
            &self.platform,
            "weight",
            "体重 kg",
            &mut self.weight,
            "decimal",
            true,
        );
        let date = self.nav.day;
        let mut day = self.data().days.get(&date).cloned().unwrap_or_default();
        ui.horizontal_wrapped(|ui| {
            if ui.button("保存").clicked() {
                let weight = self
                    .weight
                    .trim()
                    .replace('。', ".")
                    .replace('，', ".")
                    .parse::<f64>()
                    .map_err(|_| Error::Invalid("请填写有效体重"));
                if let Some(weight) = self.report(weight) {
                    day.weight_kg = Some(weight);
                    if self.mutate(|data| data.set_day(date, day.clone())) {
                        self.dismiss();
                    }
                }
            }
            if day.weight_kg.is_some() && ui.button("删除体重").clicked() {
                day.weight_kg = None;
                if self.mutate(|data| data.set_day(date, day)) {
                    self.dismiss();
                }
            }
        });
    }

    pub(super) fn weight_history(&mut self, ui: &mut Ui) {
        let mut months: BTreeMap<(i32, u32), Vec<(NaiveDate, f64, String)>> = BTreeMap::new();
        let points: Vec<_> = self
            .data()
            .days
            .iter()
            .filter_map(|(&date, day)| {
                day.weight_kg
                    .map(|weight| (date, weight, format!("{weight} kg")))
            })
            .collect();
        if points.is_empty() {
            ui.weak("还没有体重记录");
            return;
        }
        card(ui, |ui| chart(ui, "体重（kg）", &points));
        for point in points {
            months
                .entry((point.0.year(), point.0.month()))
                .or_default()
                .push(point);
        }
        for ((year, month), points) in months.into_iter().rev() {
            card(ui, |ui| {
                title(ui, format!("{year}年{month}月"));
                let first = points.first().expect("monthly weight").1;
                let last = points.last().expect("monthly weight").1;
                if points.len() == 1 {
                    ui.weak("数据不足");
                } else {
                    ui.label(format!(
                        "{first} → {last} kg　{:+.2}%",
                        (last - first) * 100.0 / first
                    ));
                }
                for (date, weight, _) in points.into_iter().rev() {
                    ui.horizontal_wrapped(|ui| {
                        ui.label(format!("{date}　{weight} kg"));
                        if ui.button("编辑").clicked() {
                            self.nav.day = date;
                            self.nav.month = date;
                            self.weight = weight.to_string();
                            self.dialog = Some(Dialog::Weight);
                            self.dirty();
                        }
                    });
                }
            });
        }
    }
}
