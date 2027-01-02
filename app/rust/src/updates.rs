use std::{
    fs::{self, File, OpenOptions},
    io::{Read, Write},
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use ureq::Body;
use url::Url;
use uuid::Uuid;

use crate::{
    services::{agent, bytes},
    store::{self, Error},
};

type Result<T> = std::result::Result<T, Error>;

const REPO: &str = "Flo-Ari/fittee";
const API: &str = "https://api.github.com/repos/Flo-Ari/fittee/releases/latest";
const APPLICATION: &str = "com.fittee.app";
const APK: &str = "fittee.apk";
const MANIFEST: &str = "android-update.json";
const MAX_JSON: usize = 256 * 1024;
const MAX_APK: u64 = 200 * 1024 * 1024;

#[derive(Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Manifest {
    schema_version: u32,
    tag: String,
    pub version: String,
    pub version_code: u64,
    pub application_id: String,
    asset: String,
    sha256: String,
    size: u64,
}

#[derive(Clone)]
pub struct Release {
    pub manifest: Manifest,
    download: Url,
}

#[derive(Deserialize)]
struct Listing {
    draft: bool,
    prerelease: bool,
    tag_name: String,
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    state: String,
    browser_download_url: Url,
    size: u64,
    digest: Option<String>,
}

impl Manifest {
    fn verify(&self, tag: &str) -> Result<()> {
        if self.schema_version != 1
            || self.asset != APK
            || !valid_tag(tag)
            || self.tag != tag
            || self.tag != format!("v{}", self.version)
            || self.application_id != APPLICATION
            || !valid_hash(&self.sha256)
            || self.version_code == 0
            || !(1..=MAX_APK).contains(&self.size)
        {
            return Err(Error::Invalid("更新清单不符合应用与发布版本要求"));
        }
        Ok(())
    }

    pub fn filename(&self) -> String {
        format!("fittee-{}-{}.apk", self.version_code, &self.sha256[..16])
    }

    pub fn verify_file(&self, path: &Path) -> Result<()> {
        let mut file = File::open(path)?;
        if file.metadata()?.len() != self.size {
            return Err(Error::Invalid("APK 大小校验失败"));
        }
        let mut hasher = Sha256::new();
        std::io::copy(&mut file, &mut hasher)?;
        if format!("{:x}", hasher.finalize()) != self.sha256 {
            return Err(Error::Invalid("APK 完整性校验失败"));
        }
        Ok(())
    }
}

fn valid_tag(tag: &str) -> bool {
    let Some(version) = tag.strip_prefix('v') else {
        return false;
    };
    let numbers: Vec<_> = version.split('.').collect();
    numbers.len() == 3
        && numbers.iter().all(|part| {
            (1..=9).contains(&part.len())
                && part.bytes().all(|byte| byte.is_ascii_digit())
                && (part.len() == 1 || !part.starts_with('0'))
        })
}

fn valid_hash(hash: &str) -> bool {
    hash.len() == 64
        && hash
            .bytes()
            .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
}

impl Listing {
    fn asset(&self, name: &str) -> Result<&Asset> {
        let mut matching = self.assets.iter().filter(|asset| asset.name == name);
        let asset = matching
            .next()
            .ok_or(Error::Invalid("更新缺少所需的发布附件"))?;
        let expected = format!(
            "https://github.com/{REPO}/releases/download/{}/{name}",
            self.tag_name
        );
        if matching.next().is_some()
            || asset.state != "uploaded"
            || asset.browser_download_url.as_str() != expected
            || asset.size == 0
            || asset
                .digest
                .as_ref()
                .is_some_and(|digest| !digest.strip_prefix("sha256:").is_some_and(valid_hash))
        {
            return Err(Error::Invalid("GitHub 附件信息无效"));
        }
        Ok(asset)
    }
}

pub fn check(installed_code: u64) -> Result<Option<Release>> {
    let mut response = agent(20)
        .get(API)
        .header("User-Agent", "Fittee-Android")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .call()
        .map_err(|_| Error::Invalid("GitHub 更新查询失败"))?;
    match response.status().as_u16() {
        404 => return Ok(None),
        200 => {}
        _ => return Err(Error::Invalid("GitHub 更新查询失败")),
    }
    let listing: Listing = serde_json::from_slice(&bytes(response.body_mut(), MAX_JSON)?)?;
    if listing.draft || listing.prerelease {
        return Ok(None);
    }
    if !valid_tag(&listing.tag_name) {
        return Err(Error::Invalid("更新标签格式无效"));
    }
    let manifest_asset = listing.asset(MANIFEST)?;
    let apk = listing.asset(APK)?;
    if manifest_asset.size > MAX_JSON as u64 || apk.size > MAX_APK {
        return Err(Error::Invalid("发布附件过大"));
    }
    let manifest_bytes = bytes(
        &mut fetch_asset(&manifest_asset.browser_download_url, 20)?,
        MAX_JSON,
    )?;
    if manifest_asset.size != manifest_bytes.len() as u64
        || manifest_asset.digest.as_ref().is_some_and(|digest| {
            digest != &format!("sha256:{:x}", Sha256::digest(&manifest_bytes))
        })
    {
        return Err(Error::Invalid("更新清单校验失败"));
    }
    let manifest: Manifest = serde_json::from_slice(&manifest_bytes)?;
    manifest.verify(&listing.tag_name)?;
    if manifest.size != apk.size
        || apk
            .digest
            .as_ref()
            .is_some_and(|digest| digest != &format!("sha256:{}", manifest.sha256))
    {
        return Err(Error::Invalid("发布附件与更新清单不一致"));
    }
    Ok((manifest.version_code > installed_code).then(|| Release {
        manifest,
        download: apk.browser_download_url.clone(),
    }))
}

fn fetch_asset(start: &Url, timeout: u64) -> Result<Body> {
    let mut url = start.clone();
    let agent = agent(timeout);
    for _ in 0..5 {
        if url.scheme() != "https"
            || url.port().is_some()
            || url.password().is_some()
            || !url.username().is_empty()
            || !matches!(
                url.host_str(),
                Some(
                    "github.com"
                        | "release-assets.githubusercontent.com"
                        | "objects.githubusercontent.com"
                        | "github-releases.githubusercontent.com"
                )
            )
        {
            return Err(Error::Invalid("更新附件的下载地址无效"));
        }
        let result = agent
            .get(url.as_str())
            .header("User-Agent", "Fittee-Android")
            .call()
            .map_err(|_| Error::Invalid("GitHub 更新附件下载失败"))?;
        match result.status().as_u16() {
            200 => return Ok(result.into_body()),
            300..=399 => {
                url = result
                    .headers()
                    .get("Location")
                    .and_then(|location| location.to_str().ok())
                    .and_then(|location| url.join(location).ok())
                    .ok_or(Error::Invalid("更新附件重定向无效"))?;
            }
            _ => return Err(Error::Invalid("GitHub 更新附件下载失败")),
        }
    }
    Err(Error::Invalid("更新附件重定向次数过多"))
}

pub fn download(
    release: &Release,
    directory: &Path,
    verify_signers: impl Fn(&Path, &Manifest) -> Result<()>,
    mut progress: impl FnMut(u32),
) -> Result<Manifest> {
    let manifest = &release.manifest;
    let path = directory.join(manifest.filename());
    fs::create_dir_all(directory)?;
    if manifest.verify_file(&path).is_ok() && verify_signers(&path, manifest).is_ok() {
        store::write_json(&directory.join("manifest.json"), manifest)?;
        return Ok(manifest.clone());
    }
    let temporary = directory.join(format!(".download-{}.apk", Uuid::new_v4()));
    let result = (|| {
        let mut source = fetch_asset(&release.download, 240)?;
        let mut input = source.as_reader().take(manifest.size + 1);
        let mut output = OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&temporary)?;
        let mut total = 0;
        let mut buffer = [0_u8; 65_536];
        loop {
            let count = input.read(&mut buffer)?;
            if count == 0 {
                break;
            }
            total += count as u64;
            if total > manifest.size {
                return Err(Error::Invalid("APK 大小校验失败"));
            }
            output.write_all(&buffer[..count])?;
            progress((total * 100 / manifest.size) as u32);
        }
        output.sync_all()?;
        manifest.verify_file(&temporary)?;
        verify_signers(&temporary, manifest)?;
        fs::rename(&temporary, &path)?;
        store::write_json(&directory.join("manifest.json"), manifest)?;
        prune(directory, Some(&path))?;
        Ok(manifest.clone())
    })();
    if result.is_err() {
        drop(fs::remove_file(&temporary));
    }
    result
}

pub fn cached(directory: &Path, installed_code: u64) -> Result<(Manifest, PathBuf)> {
    let manifest: Manifest = store::read_json(&directory.join("manifest.json"), MAX_JSON)?;
    manifest.verify(&manifest.tag)?;
    if manifest.version_code <= installed_code {
        return Err(Error::Invalid("缓存版本已安装"));
    }
    let path = directory.join(manifest.filename());
    manifest.verify_file(&path)?;
    Ok((manifest, path))
}

pub fn clear(directory: &Path) -> Result<()> {
    match fs::remove_file(directory.join("manifest.json")) {
        Ok(()) => {}
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => {}
        Err(error) => return Err(error.into()),
    }
    prune(directory, None)
}

fn prune(directory: &Path, keep: Option<&Path>) -> Result<()> {
    if !directory.is_dir() {
        return Ok(());
    }
    for entry in fs::read_dir(directory)? {
        let entry = entry?;
        let path = entry.path();
        if Some(path.as_path()) != keep
            && path.extension().is_some_and(|extension| extension == "apk")
        {
            fs::remove_file(path)?;
        }
    }
    Ok(())
}
