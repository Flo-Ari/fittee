use super::*;
use js_sys::{Date, Function, Uint8Array};
use serde::de::DeserializeOwned;
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use wasm_bindgen::{JsCast, prelude::*};
use web_sys::{Request, Response, ResponseInit, Url};

const PATH: &str = "/v1/apps/fittee/feedback";
const ISSUE: &str = "/repos/Flo-Ari/fittee/issues/5";
const REPOSITORY_ID: u32 = 1512732986;
const MAX_BODY: usize = 16_384;
const MAX_REQUEST: usize = 100_000;

#[wasm_bindgen(raw_module = "../platform.js")]
extern "C" {
    #[wasm_bindgen(catch)]
    async fn admit(env: &JsValue, key: &str) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    async fn forward(env: &JsValue, issue: &str, request: &Request) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    async fn read_bytes(request: &Request, limit: usize) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    async fn sign_assertion(
        pem: &str,
        app: &str,
        issued: f64,
        expires: f64,
    ) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    async fn github(path: &str, token: &str, json: &str) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    async fn read_json(response: &Response) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    fn transaction(storage: &JsValue, op: &Function) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    fn get(storage: &JsValue, key: &str) -> Result<JsValue, JsValue>;
    #[wasm_bindgen(catch)]
    fn put(storage: &JsValue, key: &str, value: JsValue) -> Result<(), JsValue>;
}

fn get_state<T: DeserializeOwned>(storage: &JsValue, key: &str) -> Result<Option<T>, JsValue> {
    let value = get(storage, key)?;
    if value.is_undefined() {
        return Ok(None);
    }
    serde_wasm_bindgen::from_value(value)
        .map(Some)
        .map_err(Into::into)
}

fn put_state<T: Serialize>(storage: &JsValue, key: &str, value: &T) -> Result<(), JsValue> {
    put(storage, key, serde_wasm_bindgen::to_value(value)?)
}

fn response(code: u16, body: Value) -> Result<Response, JsValue> {
    let init = ResponseInit::new();
    init.set_status(code);
    let result = Response::new_with_opt_str_and_init(Some(&body.to_string()), &init)?;
    result.headers().set("Content-Type", "application/json")?;
    result.headers().set("Cache-Control", "no-store")?;
    Ok(result)
}

fn empty(code: u16) -> Result<Response, JsValue> {
    response(code, json!({}))
}

fn receipt(code: u16, id: &str, status: &str) -> Result<Response, JsValue> {
    response(code, json!({"submissionId": id, "status": status}))
}

fn property(value: &JsValue, name: &str) -> String {
    js_sys::Reflect::get(value, &name.into())
        .ok()
        .and_then(|value| value.as_string())
        .unwrap_or_default()
}

fn positive_id(id: &str) -> bool {
    id.starts_with(|character| matches!(character, '1'..='9'))
        && id.bytes().all(|byte| byte.is_ascii_digit())
}

#[wasm_bindgen]
pub async fn edge(request: Request, env: JsValue) -> Result<Response, JsValue> {
    let url = Url::new(&request.url())?;
    let health = url.pathname() == "/healthz";
    if !url.search().is_empty() || !(health || url.pathname() == PATH) {
        return empty(404);
    }
    if request.method() != if health { "GET" } else { "POST" } {
        return empty(405);
    }
    let origin = property(&env, "FEEDBACK_ORIGIN");
    if property(&env, "FEEDBACK_ENABLED") != "true"
        || origin.is_empty()
        || !positive_id(&property(&env, "GITHUB_APP_ID"))
        || !positive_id(&property(&env, "GITHUB_INSTALLATION_ID"))
        || property(&env, "GITHUB_APP_PRIVATE_KEY").is_empty()
    {
        return empty(503);
    }
    if url.protocol() != "https:" || url.origin() != origin {
        return empty(404);
    }
    if health {
        return response(200, json!({"status": "ok"}));
    }
    let ip = request
        .headers()
        .get("CF-Connecting-IP")?
        .unwrap_or_else(|| "unknown".into());
    match admit(&env, &ip).await {
        Ok(value) if value.as_bool() == Some(false) => return empty(429),
        Ok(value) if value.as_bool() == Some(true) => {}
        _ => return empty(503),
    }
    match forward(&env, ISSUE, &request).await {
        Ok(value) => Ok(value.unchecked_into()),
        Err(_) => empty(503),
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Payload {
    body: String,
}

async fn payload(request: &Request) -> Option<Payload> {
    let value = read_bytes(request, MAX_REQUEST).await.ok()?;
    let bytes = value.dyn_into::<Uint8Array>().ok()?.to_vec();
    let payload: Payload =
        serde_json::from_slice(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes)).ok()?;
    // JavaScript trim treats U+FEFF as whitespace and U+0085 as ordinary text.
    let blank = payload
        .body
        .trim_matches(|c: char| c == '\u{feff}' || (c != '\u{85}' && c.is_whitespace()))
        .is_empty();
    (!blank && payload.body.len() <= MAX_BODY).then_some(payload)
}

#[wasm_bindgen]
pub async fn ledger(
    request: Request,
    name: String,
    storage: JsValue,
    env: JsValue,
) -> Result<Response, JsValue> {
    let url = Url::new(&request.url())?;
    if url.pathname() != PATH || !url.search().is_empty() || name != ISSUE {
        return empty(404);
    }
    if request.method() != "POST" {
        return empty(405);
    }
    let headers = request.headers();
    let id = headers.get("Idempotency-Key")?.unwrap_or_default();
    let content_type = headers.get("Content-Type")?.unwrap_or_default();
    if headers.has("Authorization")?
        || id.len() != 32
        || !id
            .bytes()
            .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
        || !content_type
            .split(';')
            .next()
            .unwrap_or_default()
            .eq_ignore_ascii_case("application/json")
    {
        return empty(400);
    }
    let Some(Payload { body }) = payload(&request).await else {
        return receipt(422, &id, "rejected");
    };
    submit(storage, env, id, body).await
}

fn atomic<F>(storage: &JsValue, callback: F) -> Result<JsValue, JsValue>
where
    F: FnOnce() -> Result<JsValue, JsValue> + 'static,
{
    let callback = Closure::once_assert_unwind_safe(callback);
    transaction(storage, callback.as_ref().unchecked_ref())
}

async fn installation_token(env: &JsValue) -> Result<String, JsValue> {
    let now = (Date::now() / 1000.0).floor();
    let assertion = sign_assertion(
        &property(env, "GITHUB_APP_PRIVATE_KEY"),
        &property(env, "GITHUB_APP_ID"),
        now - 60.0,
        now + 540.0,
    )
    .await?
    .as_string()
    .ok_or_else(|| JsValue::from_str("Invalid App assertion"))?;
    let install = property(env, "GITHUB_INSTALLATION_ID");
    let result: Response = github(
        &format!("/app/installations/{install}/access_tokens"),
        &assertion,
        &json!({"repository_ids": [REPOSITORY_ID], "permissions": {"issues": "write"}}).to_string(),
    )
    .await?
    .unchecked_into();
    if result.status() != 201 {
        return Err(JsValue::from_str("Installation authorization unavailable"));
    }
    let token = property(&read_json(&result).await?, "token");
    if !token.starts_with("ghs_") {
        return Err(JsValue::from_str("Invalid installation token"));
    }
    Ok(token)
}

async fn submit(
    storage: JsValue,
    env: JsValue,
    id: String,
    body: String,
) -> Result<Response, JsValue> {
    let key = format!("operation:{id}");
    let mut operation = Operation {
        hash: format!("{:x}", Sha256::digest(body.as_bytes())),
        status: Status::Pending,
    };
    let previous = atomic(&storage, {
        let (storage, key, id, operation) =
            (storage.clone(), key.clone(), id.clone(), operation.clone());
        move || match reserve(
            get_state(&storage, &key)?,
            &operation.hash,
            Date::now() as u64,
            get_state(&storage, "rate:retry-after")?,
            get_state(&storage, "rate:minute")?,
            get_state(&storage, "rate:day")?,
        ) {
            Reservation::Replay(code, Some(status)) => receipt(code, &id, status).map(Into::into),
            Reservation::Replay(code, None) => empty(code).map(Into::into),
            Reservation::Acquire {
                minute,
                minute_count,
                day,
                daily_count,
            } => {
                put_state(
                    &storage,
                    "rate:minute",
                    &MinuteRate {
                        minute,
                        count: minute_count,
                    },
                )?;
                put_state(
                    &storage,
                    "rate:day",
                    &DayRate {
                        day,
                        count: daily_count,
                    },
                )?;
                put_state(&storage, &key, &operation)?;
                Ok(JsValue::NULL)
            }
        }
    })?;
    if !previous.is_null() {
        return Ok(previous.unchecked_into());
    }
    // The Durable Object output gate persists the reservation before outbound I/O.
    let Ok(token) = installation_token(&env).await else {
        operation.status = Status::Retryable;
        put_state(&storage, &key, &operation)?;
        return empty(503);
    };
    let Ok(result) = github(
        &format!("{ISSUE}/comments"),
        &token,
        &json!({"body": body}).to_string(),
    )
    .await
    else {
        return empty(202);
    };
    let result: Response = result.unchecked_into();
    let status = result.status();
    let headers = result.headers();
    let retry_after = header_number(&headers, "Retry-After")?;
    let primary_limit = headers.get("X-RateLimit-Remaining")?.as_deref() == Some("0");
    if status == 429 || (status == 403 && (retry_after > 0 || primary_limit)) {
        let reset = if primary_limit {
            header_number(&headers, "X-RateLimit-Reset")?
        } else {
            0
        };
        let deadline = (Date::now() as u64)
            .saturating_add(if retry_after == 0 { 60 } else { retry_after }.saturating_mul(1000))
            .max(reset.saturating_mul(1000));
        operation.status = Status::Retryable;
        atomic(&storage, {
            let storage = storage.clone();
            move || {
                let current: u64 = get_state(&storage, "rate:retry-after")?.unwrap_or(0);
                put_state(&storage, "rate:retry-after", &deadline.max(current))?;
                put_state(&storage, &key, &operation)?;
                Ok(JsValue::NULL)
            }
        })?;
        return empty(429);
    }
    let (next, code, acknowledgment) = match status {
        201 => (Status::Sent, 201, Some("sent")),
        401 | 403 | 404 | 410 => (Status::Retryable, 503, None),
        400 | 422 => (Status::Rejected, 422, Some("rejected")),
        _ => return empty(202),
    };
    operation.status = next;
    put_state(&storage, &key, &operation)?;
    match acknowledgment {
        Some(status) => receipt(code, &id, status),
        None => empty(code),
    }
}

fn header_number(headers: &web_sys::Headers, name: &str) -> Result<u64, JsValue> {
    Ok(headers
        .get(name)?
        .and_then(|text| text.parse().ok())
        .unwrap_or(0))
}
