use serde::{Deserialize, Serialize};
use thiserror::Error;

#[derive(Debug, Error)]
pub enum ReanimeError {
    #[error("Storage error: {msg}")]
    Storage { msg: String },
    #[error("Network error: {msg}")]
    Network { msg: String },
    #[error("Invalid input: {msg}")]
    InvalidInput { msg: String },
    #[error("Item not found: {msg}")]
    NotFound { msg: String },
    #[error("Serialization error: {msg}")]
    Serialization { msg: String },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AnimeSummary {
    pub id: String,
    pub title: String,
    pub cover_url: String,
    pub status: String,
    pub episode_count: u32,
    pub rating: Option<f32>,
    pub updated_at: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct EpisodeProgress {
    pub anime_id: String,
    pub episode_number: u32,
    pub position_secs: u32,
    pub duration_secs: u32,
    pub completed: bool,
    pub updated_at: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WatchlistEntry {
    pub anime_id: String,
    pub added_at: i64,
    pub notify_releases: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ExtractedItem {
    pub title: String,
    pub link_url: String,
    pub image_url: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct HtmlExtractRule {
    pub name: String,
    pub list_url: String,
    pub item_selector: String,
    pub title_selector: String,
    pub link_selector: String,
    pub image_selector: String,
    pub video_selector: String,
}
