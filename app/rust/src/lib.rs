pub mod catalog;
pub mod services;
pub mod store;
pub mod training;
pub mod updates;

#[cfg(target_os = "android")]
mod android;
