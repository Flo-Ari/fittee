use super::*;
use std::path::Path;

impl SettingsPage {
    pub(super) fn label(self) -> &'static str {
        match self {
            Self::Data => "数据",
            Self::Preferences => "偏好",
            Self::Application => "应用",
            Self::Feedback => "反馈",
            Self::Vision => "视觉服务",
        }
    }
}

impl Fittee {
    pub(super) fn settings(&mut self, ui: &mut Ui) {
        for (page, description) in [
            (SettingsPage::Data, "导出、导入、云端备份和恢复快照"),
            (SettingsPage::Preferences, "外观和每周起始日"),
            (SettingsPage::Application, "版本、检查更新和安装"),
            (SettingsPage::Feedback, "发送建议或问题"),
            (SettingsPage::Vision, "设置照片识别接口"),
        ] {
            card(ui, |ui| {
                if ui
                    .add(Button::new(RichText::new(page.label()).size(18.0).strong()).frame(false))
                    .clicked()
                {
                    self.open(Page::Settings(page));
                }
                ui.weak(description);
            });
        }
    }

    pub(super) fn settings_page(&mut self, ui: &mut Ui, page: SettingsPage) {
        match page {
            SettingsPage::Data => self.data_settings(ui),
            SettingsPage::Preferences => self.preferences(ui),
            SettingsPage::Application => self.application(ui),
            SettingsPage::Feedback => self.feedback_settings(ui),
            SettingsPage::Vision => self.vision_settings(ui),
        }
    }

    fn preferences(&mut self, ui: &mut Ui) {
        card(ui, |ui| {
            title(ui, "外观");
            let mut selection = self.nav.appearance;
            ui.horizontal_wrapped(|ui| {
                ui.radio_value(&mut selection, Appearance::System, "跟随系统");
                ui.radio_value(&mut selection, Appearance::Light, "浅色");
                ui.radio_value(&mut selection, Appearance::Dark, "深色");
            });
            if selection != self.nav.appearance {
                self.nav.appearance = selection;
                self.dirty();
                self.save_nav();
                self.style(ui.ctx());
            }
        });
        card(ui, |ui| {
            title(ui, "每周起始日");
            let current = self.data().preferences.monday_first;
            let mut monday = current;
            ui.horizontal_wrapped(|ui| {
                ui.radio_value(&mut monday, true, "星期一");
                ui.radio_value(&mut monday, false, "星期日");
            });
            if current != monday {
                self.mutate(|data| {
                    data.preferences.monday_first = monday;
                    Ok(())
                });
            }
        });
    }

    fn data_settings(&mut self, ui: &mut Ui) {
        card(ui, |ui| {
            title(ui, "文件备份");
            ui.horizontal_wrapped(|ui| {
                if ui.button("导出").clicked() {
                    self.export(None);
                }
                if ui.button("导入").clicked() {
                    self.platform.get("import");
                }
            });
        });
        for (name, package) in [
            ("Google Drive", "com.google.android.apps.docs"),
            ("OneDrive", "com.microsoft.skydrive"),
        ] {
            card(ui, |ui| {
                title(ui, name);
                ui.horizontal_wrapped(|ui| {
                    if ui.button("上传").clicked() {
                        self.dialog = Some(Dialog::Cloud(name, package, false));
                    }
                    if ui.button("下载").clicked() {
                        self.dialog = Some(Dialog::Cloud(name, package, true));
                    }
                    if ui.button("打开云盘").clicked() {
                        self.platform.call("open-drive", package, "");
                    }
                });
            });
        }
        card(ui, |ui| {
            title(ui, "本机恢复快照");
            let snapshots = self.store.as_ref().expect("store loaded").snapshots();
            if snapshots.is_empty() {
                ui.weak("暂无快照");
            }
            for snapshot in snapshots {
                let label = snapshot
                    .file_stem()
                    .and_then(|name| name.to_str())
                    .unwrap_or("本机快照");
                if ui
                    .button(label.split('_').take(2).collect::<Vec<_>>().join(" "))
                    .clicked()
                {
                    self.prepare_restore(snapshot, false);
                }
            }
        });
    }

    pub(super) fn cloud_dialog(&mut self, ui: &mut Ui, name: &str, package: &str, download: bool) {
        if download {
            ui.label(format!(
                "在文件选择器的侧栏打开 {name}，选择备份后可以预览。"
            ));
            if ui.button("选择文件").clicked() {
                self.platform.call("import", package, "");
                self.dismiss();
            }
        } else {
            ui.label("备份包含体重和训练记录。请在云盘中确认账号、位置和上传结果。");
            if ui.button("继续上传").clicked() {
                self.export(Some(package));
                self.dismiss();
            }
        }
    }

    fn export(&mut self, drive: Option<&str>) {
        let name = format!(
            "Fittee-{}-{}.json",
            Local::now().date_naive(),
            Uuid::new_v4()
        );
        let directory = self.cache.join("backup-share");
        let staging = directory.join(&name);
        let result = (|| {
            fs::create_dir_all(&directory)?;
            prune_backup_stage(&directory);
            store::write(&staging, &self.data().encode()?)
        })();
        if self.report(result).is_some() {
            let path = staging.to_string_lossy();
            match drive {
                Some(package) => self.platform.call("share", &path, package),
                None => self.platform.call("export", &path, &name),
            };
        }
    }

    pub(super) fn prepare_restore(&mut self, path: PathBuf, staged: bool) {
        let result = store::read(&path, store::MAX_BYTES).and_then(|body| Data::decode(&body));
        if staged {
            drop(fs::remove_file(path));
        }
        if let Some(data) = self.report(result) {
            self.restore = Some(data);
            self.dialog = Some(Dialog::Import);
        }
    }

    pub(super) fn restore_dialog(&mut self, ui: &mut Ui) {
        let Some(data) = &self.restore else {
            return;
        };
        ui.label(format!(
            "{} 条训练记录，{} 条体重记录",
            data.records().len(),
            data.days
                .values()
                .filter(|day| day.weight_kg.is_some())
                .count()
        ));
        ui.label(format!(
            "{} 项动作收藏，{} 项食物收藏",
            data.favorites.exercises.len(),
            data.favorites.foods.len()
        ));
        ui.label("恢复前会保存当前数据的本机快照。");
        if ui.button("确认恢复").clicked() {
            let result = self
                .store
                .as_mut()
                .expect("store loaded")
                .restore(data.clone());
            if self.report(result).is_some() {
                self.restore = None;
                self.timing = Timing::now();
                self.save_drafts();
                self.message = Some("恢复完成".into());
                self.dismiss();
            }
        }
    }

    pub(super) fn check_updates(&mut self, ctx: &egui::Context) {
        if self.update_busy {
            return;
        }
        self.update_busy = true;
        let (version, tx, ctx) = (self.version_code, self.tx.clone(), ctx.clone());
        std::thread::spawn(move || {
            drop(tx.send(Event::Update(updates::check(version))));
            ctx.request_repaint();
        });
    }

    fn application(&mut self, ui: &mut Ui) {
        title(ui, format!("Fittee {}", self.version));
        card(ui, |ui| {
            if ui
                .add_enabled(!self.update_busy, Button::new("检查更新"))
                .clicked()
            {
                self.check_updates(ui.ctx());
            }
            if let Some(release) = &self.update {
                ui.label(format!("可用版本　{}", release.manifest.version));
                if ui
                    .add_enabled(!self.update_busy, Button::new("下载更新"))
                    .clicked()
                {
                    self.download_update(ui.ctx(), release.clone());
                }
            } else if !self.update_busy {
                ui.weak("没有可用更新");
            }
            if let Some(progress) = self.download_progress {
                ui.add(egui::ProgressBar::new(progress as f32 / 100.0).show_percentage());
            }
        });
        card(ui, |ui| {
            title(ui, "已缓存更新");
            let directory = self.cache.join("update");
            if directory.join("manifest.json").is_file() {
                if let Some(manifest) = &self.downloaded {
                    ui.label(format!("版本 {}", manifest.version));
                }
                ui.horizontal_wrapped(|ui| {
                    if ui
                        .add_enabled(!self.update_busy, Button::new("安装"))
                        .clicked()
                    {
                        let result = updates::cached(&directory, self.version_code).and_then(
                            |(manifest, path)| {
                                self.platform.verify(&path, &manifest)?;
                                Ok(path)
                            },
                        );
                        if let Some(path) = self.report(result) {
                            self.platform.call("install", &path.to_string_lossy(), "");
                        }
                    }
                    if ui
                        .add_enabled(!self.update_busy, Button::new("清除缓存"))
                        .clicked()
                        && self.report(updates::clear(&directory)).is_some()
                    {
                        self.downloaded = None;
                    }
                });
            } else {
                ui.weak("没有已下载的安装包");
            }
        });
    }

    fn download_update(&mut self, ctx: &egui::Context, release: Release) {
        self.update_busy = true;
        self.download_progress = Some(0);
        let directory = self.cache.join("update");
        let (platform, tx, ctx) = (self.platform.clone(), self.tx.clone(), ctx.clone());
        std::thread::spawn(move || {
            let mut previous = None;
            let result = updates::download(
                &release,
                &directory,
                |path, manifest| platform.verify(path, manifest),
                |progress| {
                    if previous != Some(progress) {
                        previous = Some(progress);
                        drop(tx.send(Event::Progress(progress)));
                        ctx.request_repaint();
                    }
                },
            );
            drop(tx.send(Event::Download(result)));
            ctx.request_repaint();
        });
    }

    fn feedback_settings(&mut self, ui: &mut Ui) {
        card(ui, |ui| {
            ui.label("建议会发布到 Fittee 的公开反馈串。请勿填写个人资料或密钥。");
            let path = self.root.join("feedback.json");
            let Ok(feedback) = &mut self.feedback else {
                ui.label("读取反馈草稿失败");
                return;
            };
            if feedback.pending || self.sending {
                ui.label(&feedback.draft);
            } else {
                let before = feedback.clone();
                if self.editor.field(
                    ui,
                    &self.platform,
                    "feedback",
                    "输入建议",
                    &mut feedback.draft,
                    "multiline",
                    false,
                ) {
                    feedback.id = None;
                    if let Err(error) = store::write_json(&path, feedback) {
                        *feedback = before;
                        self.message = Some(error.to_string());
                    }
                }
            }
            ui.weak(format!("{} / 16384 字节", feedback.draft.len()));
            if feedback.pending && !self.sending {
                ui.weak("上次发送结果待确认，可重试原文。");
            }
            if ui
                .add_enabled(
                    feedback.valid() && !self.sending,
                    Button::new(if self.sending {
                        "发送中…"
                    } else if feedback.pending {
                        "重试发送"
                    } else {
                        "发送反馈"
                    }),
                )
                .clicked()
            {
                if self.origin.is_empty() {
                    self.message = Some("反馈服务暂未开通".into());
                    return;
                }
                let was_pending = feedback.pending;
                let id = match feedback.reserve(&path) {
                    Ok(id) => id,
                    Err(error) => {
                        self.message = Some(error.to_string());
                        return;
                    }
                };
                self.editor.close(&self.platform);
                self.sending = true;
                let (origin, body, tx, ctx) = (
                    self.origin.clone(),
                    feedback.draft.clone(),
                    self.tx.clone(),
                    ui.ctx().clone(),
                );
                std::thread::spawn(move || {
                    let delivery = crate::services::send_feedback(&origin, id, &body);
                    drop(tx.send(Event::Feedback(delivery, was_pending)));
                    ctx.request_repaint();
                });
            }
        });
    }

    fn vision_settings(&mut self, ui: &mut Ui) {
        card(ui, |ui| {
            if self.vision_problem {
                ui.weak("无法读取旧配置，可检查设备密钥后重试或重新填写。");
            }
            for (label, input, kind) in [
                ("HTTPS 服务地址", &mut self.vision_draft.address, "text"),
                ("API 密钥", &mut self.vision_draft.key, "secret"),
                ("视觉模型", &mut self.vision_draft.model, "text"),
            ] {
                ui.weak(label);
                self.editor
                    .field(ui, &self.platform, label, label, input, kind, false);
            }
            ui.horizontal_wrapped(|ui| {
                if ui.button("保存配置").clicked() {
                    let valid = self.vision_draft.endpoint();
                    if self.report(valid).is_some() {
                        match serde_json::to_string(&self.vision_draft) {
                            Ok(value) if self.platform.call("vault-save", &value, "") == "ok" => {
                                self.editor.close(&self.platform);
                                self.vision = self.vision_draft.clone();
                                self.vision_problem = false;
                                self.message = Some("配置已保存".into());
                            }
                            _ => self.message = Some("无法保存视觉配置".into()),
                        }
                    }
                }
                if ui.button("清除配置").clicked() {
                    self.dialog = Some(Dialog::ClearVision);
                }
            });
        });
    }

    pub(super) fn clear_vision_dialog(&mut self, ui: &mut Ui) {
        if ui.button("清除").clicked() {
            if self.platform.get("vault-clear") == "ok" {
                self.vision = VisionConfig::default();
                self.vision_draft = VisionConfig::default();
                self.vision_problem = false;
                self.dismiss();
            } else {
                self.message = Some("无法清除视觉配置".into());
            }
        }
    }

    pub(super) fn receive(&mut self, event: Event) {
        match event {
            Event::Feedback(mut result, was_pending) => {
                self.sending = false;
                if let Ok(feedback) = &mut self.feedback
                    && feedback
                        .receive(&self.root.join("feedback.json"), result, was_pending)
                        .is_err()
                {
                    result = Delivery::Persistence;
                }
                self.message = Some(
                    match result {
                        Delivery::Sent => "反馈已发送",
                        Delivery::Rejected => "反馈未通过验证，可编辑后重发",
                        Delivery::Unreached if !was_pending => "发送失败，请检查网络",
                        Delivery::Persistence => "无法保存发送结果，重试会沿用原编号",
                        _ => "发送结果待确认，可重试原文",
                    }
                    .into(),
                );
            }
            Event::Update(result) => {
                self.update_busy = false;
                match result {
                    Ok(next) => self.update = next,
                    Err(error) if self.page() == Page::Settings(SettingsPage::Application) => {
                        self.message = Some(error.to_string())
                    }
                    Err(_) => {}
                }
            }
            Event::Progress(progress) => self.download_progress = Some(progress),
            Event::Download(result) => {
                self.update_busy = false;
                self.download_progress = None;
                if let Some(manifest) = self.report(result) {
                    self.downloaded = Some(manifest);
                    self.message = Some("更新已下载".into());
                }
            }
            Event::Vision(result) => {
                self.vision_busy = false;
                self.photo = None;
                self.photo_texture = None;
                if let Some(suggestions) = self.report(result) {
                    if suggestions.is_empty() {
                        self.message = Some("照片中未识别到食物".into());
                    }
                    self.predictions = suggestions;
                }
            }
        }
    }
}

fn prune_backup_stage(directory: &Path) {
    if let Ok(entries) = fs::read_dir(directory) {
        for entry in entries.flatten() {
            let expired = entry
                .metadata()
                .and_then(|metadata| metadata.modified())
                .is_ok_and(|modified| modified.elapsed().is_ok_and(|age| age.as_secs() > 86_400));
            if expired
                && entry
                    .path()
                    .extension()
                    .is_some_and(|extension| extension == "json")
            {
                drop(fs::remove_file(entry.path()));
            }
        }
    }
}
