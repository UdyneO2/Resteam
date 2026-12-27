mod models;
mod network;
mod store;

use std::sync::Arc;
pub use models::{AnimeSummary, EpisodeProgress, ReanimeError, WatchlistEntry};
use network::HttpClient;
use store::Store;

uniffi::include_scaffolding!("reanime");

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
}
