use super::*;

impl Fittee {
    pub(super) fn energy_filters(&mut self, ui: &mut Ui) {
        let mut categories = vec!["全部", "收藏", "计算工具"];
        for food in &self.foods {
            if !categories.contains(&food.group) {
                categories.push(food.group);
            }
        }
        ScrollArea::horizontal()
            .id_salt("food-groups")
            .show(ui, |ui| {
                ui.horizontal(|ui| {
                    for category in categories {
                        if ui
                            .selectable_label(self.nav.food_filter == category, category)
                            .clicked()
                        {
                            self.nav.food_filter = category.into();
                            self.dirty();
                        }
                    }
                });
            });
        if self.nav.food_filter != "计算工具" {
            if self.editor.field(
                ui,
                &self.platform,
                "food-search",
                "搜索食物",
                &mut self.nav.food_query,
                "text",
                false,
            ) {
                self.scroll_request = Some(false);
                self.dirty();
            }
            ui.horizontal_wrapped(|ui| {
                if !self.nav.food_query.is_empty() && ui.button("清空搜索").clicked() {
                    self.editor.close(&self.platform);
                    self.nav.food_query.clear();
                    self.scroll_request = Some(false);
                    self.dirty();
                }
                if ui.button("拍照识别").clicked() {
                    self.camera();
                }
            });
        }
    }

    pub(super) fn energy(&mut self, ui: &mut Ui) {
        if matches!(self.nav.food_filter.as_str(), "全部" | "计算工具")
            && self.nav.food_query.is_empty()
        {
            card(ui, |ui| {
                title(ui, "热量计算");
                ui.horizontal_wrapped(|ui| {
                    if ui.button("基础代谢").clicked() {
                        self.open_energy_tool(None);
                    }
                    for (index, tool) in catalog::ACTIVITIES.iter().enumerate() {
                        if ui.button(tool.label).clicked() {
                            self.open_energy_tool(Some(index));
                        }
                    }
                });
            });
            if self.nav.food_filter == "计算工具" {
                return;
            }
        }
        if self.nav.food_filter == "计算工具" {
            if ui.button("显示计算工具").clicked() {
                self.nav.food_query.clear();
                self.dirty();
            }
            return;
        }
        if !self.predictions.is_empty() {
            let predictions = self.predictions.clone();
            card(ui, |ui| {
                title(ui, "识别结果");
                for name in predictions {
                    if ui.button(&name).clicked() {
                        self.editor.close(&self.platform);
                        self.nav.food_query = name;
                        self.nav.food_filter = "全部".into();
                        self.dirty();
                    }
                }
                if ui.button("清除识别结果").clicked() {
                    self.predictions.clear();
                }
            });
        }
        let filter = self.nav.food_filter.as_str();
        let group = (!matches!(filter, "全部" | "收藏")).then_some(filter);
        let names: Vec<_> = catalog::search(&self.foods, &self.nav.food_query, group)
            .into_iter()
            .filter(|food| filter != "收藏" || self.data().favorites.foods.contains(food.name))
            .map(|food| (food.name, food.portion, food.grams, food.kcal_per_100))
            .collect();
        if names.is_empty() {
            ui.weak("没有符合条件的食物");
        }
        let row_height = 76.0;
        let viewport_start = ui.clip_rect().top();
        let viewport_end = ui.clip_rect().bottom();
        for (name, portion, grams, calories) in names {
            // Keep the full scroll extent while skipping layout for off-screen rows.
            let top = ui.next_widget_position().y;
            if top + row_height < viewport_start || top > viewport_end {
                ui.allocate_space(vec2(ui.available_width(), row_height));
                continue;
            }
            card(ui, |ui| {
                ui.set_min_height(row_height - 26.0);
                if ui.button(RichText::new(name).size(16.0).strong()).clicked() {
                    self.grams = grams.to_string();
                    self.portions = "1".into();
                    self.open(Page::Food(name.into()));
                }
                ui.weak(format!("1{portion} ≈ {grams} g　{calories} kcal / 100 g"));
            });
        }
    }

    pub(super) fn food_detail(&mut self, ui: &mut Ui, name: &str) {
        let Some(food) = self.foods.iter().find(|food| food.name == name) else {
            return;
        };
        let (name, grams, portion, per_100, source) = (
            food.name,
            food.grams,
            food.portion,
            food.kcal_per_100,
            food.source,
        );
        let current_favorite = self.data().favorites.foods.contains(name);
        card(ui, |ui| {
            ui.label(format!("{per_100} kcal / 100 g"));
            ui.label(format!(
                "常用份量　1{portion} ≈ {grams} g · {:.1} kcal",
                grams * f64::from(per_100) / 100.0
            ));
            if ui
                .button(if current_favorite {
                    "★ 取消收藏"
                } else {
                    "☆ 收藏食物"
                })
                .clicked()
            {
                self.mutate(|data| {
                    toggle(&mut data.favorites.foods, name.to_owned());
                    Ok(())
                });
            }
        });
        card(ui, |ui| {
            title(ui, "按份数或重量换算");
            ui.weak(format!("份数（{portion}）"));
            if self.editor.field(
                ui,
                &self.platform,
                "portions",
                "份数",
                &mut self.portions,
                "decimal",
                true,
            ) {
                self.grams = decimal(&self.portions)
                    .map(|portions| trim_number(portions * grams))
                    .unwrap_or_default();
            }
            ui.weak("重量（g）");
            if self.editor.field(
                ui,
                &self.platform,
                "grams",
                "克数",
                &mut self.grams,
                "decimal",
                true,
            ) {
                self.portions = decimal(&self.grams)
                    .map(|weight| trim_number(weight / grams))
                    .unwrap_or_default();
            }
            match decimal(&self.grams).filter(|weight| (0.0..=100_000.0).contains(weight)) {
                Some(weight) => title(
                    ui,
                    format!("{:.1} kcal", weight * f64::from(per_100) / 100.0),
                ),
                None => {
                    ui.weak("克数须为 0–100000");
                }
            }
            ui.weak(format!("USDA SR28 · {source}"));
        });
    }

    fn open_energy_tool(&mut self, tool: Option<usize>) {
        let weight = self
            .data()
            .days
            .values()
            .rev()
            .find_map(|day| day.weight_kg)
            .map(|kg| kg.to_string())
            .unwrap_or_default();
        self.resting = [weight.clone(), String::new(), String::new()];
        self.duration = [weight, String::new()];
        self.intensity = 0;
        self.open(Page::EnergyTool(tool));
    }

    pub(super) fn energy_tool(&mut self, ui: &mut Ui, index: Option<usize>) {
        let platform = &self.platform;
        card(ui, |ui| {
            if let Some(tool) = index.and_then(|index| catalog::ACTIVITIES.get(index)) {
                for (index, intensity) in tool.intensities.iter().enumerate() {
                    ui.radio_value(&mut self.intensity, index, intensity.label);
                }
                ui.weak("体重（kg）");
                self.editor.field(
                    ui,
                    platform,
                    "weight",
                    "体重 kg",
                    &mut self.duration[0],
                    "decimal",
                    true,
                );
                ui.weak("时长（分钟）");
                self.editor.field(
                    ui,
                    platform,
                    "duration",
                    "时长（分钟）",
                    &mut self.duration[1],
                    "decimal",
                    true,
                );
                let intensity = &tool.intensities[self.intensity.min(tool.intensities.len() - 1)];
                if let (Some(kg), Some(minutes)) =
                    (decimal(&self.duration[0]), decimal(&self.duration[1]))
                    && let Some(kcal) = catalog::activity(kg, minutes, intensity)
                {
                    title(ui, format!("{kcal:.1} kcal"));
                } else {
                    ui.weak("请输入有效的体重与时长");
                }
                ui.hyperlink_to(
                    format!("活动汇编 · {}", intensity.code),
                    format!("https://pacompendium.com/{}/", tool.section),
                );
            } else {
                ui.horizontal_wrapped(|ui| {
                    ui.radio_value(&mut self.male, true, "男性");
                    ui.radio_value(&mut self.male, false, "女性");
                });
                for (index, label) in ["体重 kg", "身高 cm", "年龄"].into_iter().enumerate() {
                    ui.weak(label);
                    self.editor.field(
                        ui,
                        platform,
                        label,
                        label,
                        &mut self.resting[index],
                        if index == 2 { "integer" } else { "decimal" },
                        true,
                    );
                }
                if let (Some(kg), Some(cm), Ok(age)) = (
                    decimal(&self.resting[0]),
                    decimal(&self.resting[1]),
                    self.resting[2].parse(),
                ) && let Some(kcal) = catalog::resting(kg, cm, age, self.male)
                {
                    title(ui, format!("{kcal:.1} kcal/天"));
                } else {
                    ui.weak("请填写有效的体重、身高和年龄（19–78 岁）");
                }
                ui.hyperlink_to(
                    "Mifflin–St Jeor",
                    "https://pubmed.ncbi.nlm.nih.gov/2305711/",
                );
            }
        });
    }

    fn camera(&mut self) {
        if self.vision.endpoint().is_err() {
            self.message = Some("请先在「设置 → 视觉服务」配置识别接口".into());
            return;
        }
        let folder = self.cache.join("photo");
        if fs::create_dir_all(&folder).is_err() {
            self.message = Some("无法创建相机临时文件".into());
            return;
        }
        self.editor.close(&self.platform);
        self.platform.call(
            "photo",
            &folder
                .join(format!("{}.jpg", Uuid::new_v4()))
                .to_string_lossy(),
            "",
        );
    }

    pub(super) fn preview_photo(&mut self, ctx: &egui::Context, path: PathBuf) {
        match image::open(&path) {
            Ok(image) => {
                let image = image.to_rgba8();
                let color = egui::ColorImage::from_rgba_unmultiplied(
                    [image.width() as usize, image.height() as usize],
                    image.as_raw(),
                );
                self.photo_texture =
                    Some(ctx.load_texture("food-photo", color, egui::TextureOptions::LINEAR));
                self.photo = Some(path);
                self.dialog = Some(Dialog::Photo);
            }
            Err(_) => {
                drop(fs::remove_file(path));
                self.message = Some("无法读取照片".into());
            }
        }
    }

    pub(super) fn photo_dialog(&mut self, ui: &mut Ui) {
        if let Some(texture) = &self.photo_texture {
            ui.add(egui::Image::new(texture).max_size(vec2(ui.available_width(), 220.0)));
        }
        ui.label("确认后会把照片发送到你配置的视觉服务。");
        if let Some(path) = self.photo.clone()
            && ui
                .add_enabled(!self.vision_busy, Button::new("确认发送"))
                .clicked()
        {
            self.vision_busy = true;
            let config = self.vision.clone();
            let tx = self.tx.clone();
            let ctx = ui.ctx().clone();
            std::thread::spawn(move || {
                let image = store::read(&path, 8 * 1024 * 1024)
                    .and_then(|image| crate::services::recognize(&config, &image));
                drop(fs::remove_file(path));
                drop(tx.send(Event::Vision(image)));
                ctx.request_repaint();
            });
            self.dismiss();
        }
    }
}

fn decimal(text: &str) -> Option<f64> {
    text.trim()
        .replace('。', ".")
        .replace('，', ".")
        .parse::<f64>()
        .ok()
        .filter(|number| number.is_finite())
}

fn trim_number(number: f64) -> String {
    format!("{number:.2}")
        .trim_end_matches('0')
        .trim_end_matches('.')
        .to_owned()
}
