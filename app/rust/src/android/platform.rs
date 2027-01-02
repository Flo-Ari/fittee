use std::{path::Path, sync::Mutex};

use android_activity::AndroidApp;
use eframe::egui;
use jni::{
    JavaVM, jni_sig, jni_str,
    objects::{JObject, JString},
    refs::Global,
};

use crate::store::Error;
use crate::updates::Manifest;

static REPAINT: Mutex<Option<egui::Context>> = Mutex::new(None);

pub fn repaint(ctx: Option<egui::Context>) {
    if let Ok(mut context) = REPAINT.lock() {
        *context = ctx;
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_fittee_app_MainActivity_nativeWake(
    _env: *mut jni::sys::JNIEnv,
    _class: jni::sys::jclass,
) {
    if let Ok(context) = REPAINT.lock()
        && let Some(context) = &*context
    {
        context.request_repaint();
    }
}

#[derive(Clone)]
pub struct Platform(pub AndroidApp);

impl Platform {
    pub fn call(&self, operation: &str, first: &str, second: &str) -> String {
        // AndroidApp owns the global Java activity reference for this call's lifetime.
        let vm = unsafe { JavaVM::from_raw(self.0.vm_as_ptr().cast()) };
        let result: jni::errors::Result<String> = vm.attach_current_thread(|env| {
            let raw = self.0.activity_as_ptr().cast();
            let activity = unsafe { env.as_cast_raw::<Global<JObject>>(&raw)? };
            let operation = env.new_string(operation)?;
            let first = env.new_string(first)?;
            let second = env.new_string(second)?;
            let result = env
                .call_method(
                    activity,
                    jni_str!("platform"),
                    jni_sig!(
                        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"
                    ),
                    &[(&operation).into(), (&first).into(), (&second).into()],
                )?
                .l()?;
            let text = env.cast_local::<JString>(result)?;
            text.try_to_string(env)
        });
        result.unwrap_or_default()
    }

    pub fn get(&self, operation: &str) -> String {
        self.call(operation, "", "")
    }

    pub fn verify(&self, path: &Path, manifest: &Manifest) -> Result<(), Error> {
        let expected = serde_json::to_string(manifest)?;
        if self.call("verify-apk", &path.to_string_lossy(), &expected) == "ok" {
            Ok(())
        } else {
            Err(Error::Invalid("APK 应用标识、版本或签名校验失败"))
        }
    }
}
