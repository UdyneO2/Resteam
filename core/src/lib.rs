mod extractor;
mod models;
mod network;
mod store;

use std::sync::Arc;
pub use models::{
    AnimeSummary, EpisodeProgress, ExtractedItem, HtmlExtractRule, ReanimeError, WatchlistEntry,
};
use network::HttpClient;
use store::Store;

uniffi::include_scaffolding!("reanime");

pub const DEFAULT_SOURCE_URL: &str = "https://api.jikan.moe/v4";
const SOURCE_KEY: &str = "catalog_source_url";

pub struct ReanimeClient {
    store: Store,
    http: HttpClient,
}

pub fn open_client(db_path: String) -> Result<Arc<ReanimeClient>, ReanimeError> {
    Ok(Arc::new(ReanimeClient {
        store: Store::open(&db_path)?,
        http: HttpClient::new()?,
    }))
}

impl ReanimeClient {
    pub fn upsert_anime(&self, item: AnimeSummary) -> Result<(), ReanimeError> {
        self.store.upsert_anime(&item)
    }

    pub fn search_anime(&self, query: String, limit: u32) -> Result<Vec<AnimeSummary>, ReanimeError> {
        self.store.search_anime(&query, limit)
    }

    pub fn save_progress(&self, progress: EpisodeProgress) -> Result<(), ReanimeError> {
        self.store.save_progress(&progress)
    }

    pub fn get_progress(
        &self,
        anime_id: String,
        episode_number: u32,
    ) -> Result<Option<EpisodeProgress>, ReanimeError> {
        self.store.get_progress(&anime_id, episode_number)
    }

    pub fn toggle_watchlist(
        &self,
        anime_id: String,
        notify_releases: bool,
        now_epoch: i64,
    ) -> Result<(), ReanimeError> {
        self.store.toggle_watchlist(&anime_id, notify_releases, now_epoch)
    }

    pub fn list_watchlist(&self) -> Result<Vec<WatchlistEntry>, ReanimeError> {
        self.store.list_watchlist()
    }

    pub fn prune_expired_cache(&self, now_epoch: i64) -> Result<(), ReanimeError> {
        self.store.prune_expired_cache(now_epoch)
    }

    pub fn fetch_json_with_retry(&self, url: String, max_retries: u32) -> Result<String, ReanimeError> {
        self.http.fetch_json_with_retry(&url, max_retries)
    }

    pub fn sync_jikan_catalog(
        &self,
        query: String,
        now_epoch: i64,
    ) -> Result<Vec<AnimeSummary>, ReanimeError> {
        let q = query.trim();
        let base = self.get_source_url()?;
        let trimmed_base = base.trim_end_matches('/');
        let url = if q.is_empty() {
            format!("{trimmed_base}/top/anime?limit=20")
        } else {
            let encoded = q.replace(' ', "%20");
            format!("{trimmed_base}/anime?q={encoded}&limit=20")
        };
        let body = self.http.fetch_json_with_retry(&url, 2)?;
        let items = extractor::parse_jikan_response(&body, now_epoch)?;
        for item in &items {
            self.store.upsert_anime(item)?;
        }
        Ok(items)
    }

    pub fn extract_html_list(
        &self,
        rule: HtmlExtractRule,
    ) -> Result<Vec<ExtractedItem>, ReanimeError> {
        let html = self.http.fetch_json_with_retry(&rule.list_url, 1)?;
        extractor::parse_html_list(&html, &rule.list_url, &rule)
    }

    pub fn extract_video_sources(
        &self,
        page_url: String,
        video_selector: String,
    ) -> Result<Vec<String>, ReanimeError> {
        let html = self.http.fetch_json_with_retry(&page_url, 1)?;
        extractor::parse_video_sources(&html, &page_url, &video_selector)
    }

    pub fn get_source_url(&self) -> Result<String, ReanimeError> {
        Ok(self
            .store
            .get_setting(SOURCE_KEY)?
            .filter(|v| !v.trim().is_empty())
            .unwrap_or_else(|| DEFAULT_SOURCE_URL.to_string()))
    }

    pub fn set_source_url(&self, url: String) -> Result<(), ReanimeError> {
        let trimmed = url.trim();
        if !trimmed.starts_with("https://") {
            return Err(ReanimeError::InvalidInput {
                msg: "Source URL must start with https://".into(),
            });
        }
        self.store.set_setting(SOURCE_KEY, trimmed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn watchlist_and_progress_roundtrip() {
        let client = open_client(":memory:".into()).unwrap();
        client
            .upsert_anime(AnimeSummary {
                id: "demo-1".into(),
                title: "Sample Series".into(),
                cover_url: "https://example.com/cover.jpg".into(),
                status: "airing".into(),
                episode_count: 12,
                rating: Some(8.4),
                updated_at: 100,
            })
            .unwrap();
        assert_eq!(client.search_anime("Sample".into(), 10).unwrap().len(), 1);
        client.toggle_watchlist("demo-1".into(), true, 101).unwrap();
        assert_eq!(client.list_watchlist().unwrap().len(), 1);
        client
            .save_progress(EpisodeProgress {
                anime_id: "demo-1".into(),
                episode_number: 1,
                position_secs: 420,
                duration_secs: 1440,
                completed: false,
                updated_at: 102,
            })
            .unwrap();
        assert_eq!(
            client.get_progress("demo-1".into(), 1).unwrap().unwrap().position_secs,
            420
        );
    }

    #[test]
    fn rejects_invalid_progress_and_http_url() {
        let client = open_client(":memory:".into()).unwrap();
        let bad = client.save_progress(EpisodeProgress {
            anime_id: "demo-1".into(),
            episode_number: 1,
            position_secs: 2000,
            duration_secs: 1440,
            completed: false,
            updated_at: 103,
        });
        assert!(matches!(bad, Err(ReanimeError::InvalidInput { .. })));
        assert!(matches!(
            client.fetch_json_with_retry("http://insecure.example".into(), 0),
            Err(ReanimeError::InvalidInput { .. })
        ));
    }

    #[test]
    fn parses_html_list_and_video_sources() {
        let html = r#"
            <div class="card">
                <a class="link" href="/watch/ep-1"><h3 class="title">Episode 1</h3></a>
                <img class="thumb" data-src="//cdn.example.com/ep1.jpg" />
            </div>
            <video><source src="/media/ep1.m3u8" type="application/x-mpegURL" /></video>
        "#;
        let rule = HtmlExtractRule {
            name: "Demo".into(),
            list_url: "https://site.example.com/list".into(),
            item_selector: ".card".into(),
            title_selector: ".title".into(),
            link_selector: ".link".into(),
            image_selector: ".thumb".into(),
            video_selector: "".into(),
        };
        let items = extractor::parse_html_list(html, &rule.list_url, &rule).unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].title, "Episode 1");
        assert_eq!(items[0].link_url, "https://site.example.com/watch/ep-1");
        assert_eq!(items[0].image_url, "https://cdn.example.com/ep1.jpg");

        let sources = extractor::parse_video_sources(html, &rule.list_url, "").unwrap();
        assert_eq!(sources, vec!["https://site.example.com/media/ep1.m3u8"]);
    }
}
