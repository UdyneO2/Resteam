use std::thread;
use std::time::Duration;
use reqwest::blocking::Client;
use crate::models::ReanimeError;

pub struct HttpClient {
    inner: Client,
}

impl HttpClient {
    pub fn new() -> Result<Self, ReanimeError> {
        let inner = Client::builder()
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(20))
            .user_agent("Reanime/0.1.0 (Android; Rust)")
            .build()
            .map_err(|e| ReanimeError::Network { msg: e.to_string() })?;
        Ok(Self { inner })
    }

    pub fn fetch_json_with_retry(&self, url: &str, max_retries: u32) -> Result<String, ReanimeError> {
        if !url.starts_with("https://") {
            return Err(ReanimeError::InvalidInput { msg: "Only https:// endpoints are allowed".into() });
        }
        let retries = max_retries.min(4);
        let mut last_err = String::new();
        for attempt in 0..=retries {
            match self.inner.get(url).send() {
                Ok(resp) if resp.status().is_success() => {
                    return resp.text().map_err(|e| ReanimeError::Network { msg: e.to_string() });
                }
                Ok(resp) => {
                    let status = resp.status();
                    if status.is_client_error() && status.as_u16() != 429 {
                        return Err(ReanimeError::Network { msg: format!("HTTP {status}") });
                    }
                    last_err = format!("HTTP {status}");
                }
                Err(e) => {
                    last_err = e.to_string();
                }
            }
            if attempt < retries {
                thread::sleep(Duration::from_millis(250 * (1 << attempt)));
            }
        }
        Err(ReanimeError::Network { msg: last_err })
    }
}
