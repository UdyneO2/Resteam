use std::sync::Mutex;
use rusqlite::{params, Connection, OptionalExtension};
use crate::models::{AnimeSummary, EpisodeProgress, ReanimeError, WatchlistEntry};

pub struct Store {
    conn: Mutex<Connection>,
}

impl Store {
    pub fn open(path: &str) -> Result<Self, ReanimeError> {
        let conn = Connection::open(path).map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.pragma_update(None, "journal_mode", "WAL")
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.execute_batch(
            "CREATE TABLE IF NOT EXISTS anime (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                cover_url TEXT NOT NULL,
                status TEXT NOT NULL,
                episode_count INTEGER NOT NULL,
                rating REAL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS episode_progress (
                anime_id TEXT NOT NULL,
                episode_number INTEGER NOT NULL,
                position_secs INTEGER NOT NULL,
                duration_secs INTEGER NOT NULL,
                completed INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (anime_id, episode_number)
            );
            CREATE TABLE IF NOT EXISTS watchlist (
                anime_id TEXT PRIMARY KEY,
                added_at INTEGER NOT NULL,
                notify_releases INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS http_cache (
                cache_key TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                expires_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            );",
        )
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        Ok(Self { conn: Mutex::new(conn) })
    }

    pub fn upsert_anime(&self, item: &AnimeSummary) -> Result<(), ReanimeError> {
        if item.id.trim().is_empty() || item.title.trim().is_empty() {
            return Err(ReanimeError::InvalidInput { msg: "id and title cannot be empty".into() });
        }
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.execute(
            "INSERT INTO anime (id, title, cover_url, status, episode_count, rating, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT(id) DO UPDATE SET
               title = excluded.title,
               cover_url = excluded.cover_url,
               status = excluded.status,
               episode_count = excluded.episode_count,
               rating = excluded.rating,
               updated_at = excluded.updated_at",
            params![
                item.id,
                item.title,
                item.cover_url,
                item.status,
                item.episode_count,
                item.rating,
                item.updated_at
            ],
        )
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub fn search_anime(&self, query: &str, limit: u32) -> Result<Vec<AnimeSummary>, ReanimeError> {
        let pattern = format!("%{}%", query.trim());
        let capped = limit.clamp(1, 100);
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let mut stmt = conn
            .prepare(
                "SELECT id, title, cover_url, status, episode_count, rating, updated_at
                 FROM anime WHERE title LIKE ?1 ORDER BY updated_at DESC LIMIT ?2",
            )
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let rows = stmt
            .query_map(params![pattern, capped], |row| {
                Ok(AnimeSummary {
                    id: row.get(0)?,
                    title: row.get(1)?,
                    cover_url: row.get(2)?,
                    status: row.get(3)?,
                    episode_count: row.get(4)?,
                    rating: row.get(5)?,
                    updated_at: row.get(6)?,
                })
            })
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| ReanimeError::Storage { msg: e.to_string() })?);
        }
        Ok(out)
    }

    pub fn save_progress(&self, p: &EpisodeProgress) -> Result<(), ReanimeError> {
        if p.duration_secs > 0 && p.position_secs > p.duration_secs {
            return Err(ReanimeError::InvalidInput { msg: "position exceeds duration".into() });
        }
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.execute(
            "INSERT INTO episode_progress
                (anime_id, episode_number, position_secs, duration_secs, completed, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(anime_id, episode_number) DO UPDATE SET
               position_secs = excluded.position_secs,
               duration_secs = excluded.duration_secs,
               completed = excluded.completed,
               updated_at = excluded.updated_at",
            params![
                p.anime_id,
                p.episode_number,
                p.position_secs,
                p.duration_secs,
                i32::from(p.completed),
                p.updated_at
            ],
        )
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub fn get_progress(
        &self,
        anime_id: &str,
        episode_number: u32,
    ) -> Result<Option<EpisodeProgress>, ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.query_row(
            "SELECT anime_id, episode_number, position_secs, duration_secs, completed, updated_at
             FROM episode_progress WHERE anime_id = ?1 AND episode_number = ?2",
            params![anime_id, episode_number],
            |row| {
                let done: i32 = row.get(4)?;
                Ok(EpisodeProgress {
                    anime_id: row.get(0)?,
                    episode_number: row.get(1)?,
                    position_secs: row.get(2)?,
                    duration_secs: row.get(3)?,
                    completed: done != 0,
                    updated_at: row.get(5)?,
                })
            },
        )
        .optional()
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })
    }

    pub fn toggle_watchlist(
        &self,
        anime_id: &str,
        notify_releases: bool,
        now_epoch: i64,
    ) -> Result<(), ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let exists: Option<String> = conn
            .query_row(
                "SELECT anime_id FROM watchlist WHERE anime_id = ?1",
                params![anime_id],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        if exists.is_some() {
            conn.execute("DELETE FROM watchlist WHERE anime_id = ?1", params![anime_id])
                .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        } else {
            conn.execute(
                "INSERT INTO watchlist (anime_id, added_at, notify_releases) VALUES (?1, ?2, ?3)",
                params![anime_id, now_epoch, i32::from(notify_releases)],
            )
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        }
        Ok(())
    }

    pub fn list_watchlist(&self) -> Result<Vec<WatchlistEntry>, ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let mut stmt = conn
            .prepare("SELECT anime_id, added_at, notify_releases FROM watchlist ORDER BY added_at DESC")
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let rows = stmt
            .query_map([], |r| {
                let notify: i32 = r.get(2)?;
                Ok(WatchlistEntry {
                    anime_id: r.get(0)?,
                    added_at: r.get(1)?,
                    notify_releases: notify != 0,
                })
            })
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row.map_err(|e| ReanimeError::Storage { msg: e.to_string() })?);
        }
        Ok(out)
    }

    pub fn prune_expired_cache(&self, now_epoch: i64) -> Result<(), ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.execute("DELETE FROM http_cache WHERE expires_at <= ?1", params![now_epoch])
            .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        Ok(())
    }

    pub fn get_setting(&self, key: &str) -> Result<Option<String>, ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.query_row(
            "SELECT value FROM settings WHERE key = ?1",
            params![key],
            |row| row.get(0),
        )
        .optional()
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })
    }

    pub fn set_setting(&self, key: &str, value: &str) -> Result<(), ReanimeError> {
        let conn = self.conn.lock().map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        conn.execute(
            "INSERT INTO settings (key, value) VALUES (?1, ?2)
             ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            params![key, value],
        )
        .map_err(|e| ReanimeError::Storage { msg: e.to_string() })?;
        Ok(())
    }
}
