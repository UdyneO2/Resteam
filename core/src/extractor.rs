use scraper::{Html, Selector};
use serde_json::Value;
use crate::models::{AnimeSummary, ExtractedItem, HtmlExtractRule, ReanimeError};

fn parse_selector(raw: &str) -> Result<Selector, ReanimeError> {
    Selector::parse(raw).map_err(|_| ReanimeError::InvalidInput {
        msg: format!("Invalid CSS selector: {raw}"),
    })
}

fn resolve_url(base_url: &str, candidate: &str) -> String {
    let c = candidate.trim();
    if c.starts_with("https://") || c.starts_with("http://") {
        return c.to_string();
    }
    if c.starts_with("//") {
        return format!("https:{c}");
    }
    if c.starts_with('/') {
        if let Some(scheme_end) = base_url.find("://") {
            let rest = &base_url[scheme_end + 3..];
            let host = rest.split('/').next().unwrap_or(rest);
            let scheme = &base_url[..scheme_end];
            return format!("{scheme}://{host}{c}");
        }
    }
    c.to_string()
}

pub fn parse_html_list(
    html: &str,
    base_url: &str,
    rule: &HtmlExtractRule,
) -> Result<Vec<ExtractedItem>, ReanimeError> {
    let doc = Html::parse_document(html);
    let item_sel = parse_selector(&rule.item_selector)?;
    let title_sel = parse_selector(&rule.title_selector)?;
    let link_sel = parse_selector(&rule.link_selector)?;
    let img_sel = if rule.image_selector.trim().is_empty() {
        None
    } else {
        Some(parse_selector(&rule.image_selector)?)
    };

    let mut out = Vec::new();
    for el in doc.select(&item_sel) {
        let title = el
            .select(&title_sel)
            .next()
            .map(|n| n.text().collect::<Vec<_>>().join(" ").trim().to_string())
            .unwrap_or_default();
        if title.is_empty() {
            continue;
        }
        let link_url = el
            .select(&link_sel)
            .next()
            .and_then(|n| n.value().attr("href"))
            .map(|h| resolve_url(base_url, h))
            .unwrap_or_default();
        let image_url = img_sel
            .as_ref()
            .and_then(|s| el.select(s).next())
            .and_then(|n| n.value().attr("src").or_else(|| n.value().attr("data-src")))
            .map(|src| resolve_url(base_url, src))
            .unwrap_or_default();
        out.push(ExtractedItem {
            title,
            link_url,
            image_url,
        });
    }
    Ok(out)
}

pub fn parse_video_sources(
    html: &str,
    base_url: &str,
    selector_raw: &str,
) -> Result<Vec<String>, ReanimeError> {
    let doc = Html::parse_document(html);
    let sel_str = if selector_raw.trim().is_empty() {
        "video[src], video source[src], source[src]"
    } else {
        selector_raw.trim()
    };
    let sel = parse_selector(sel_str)?;
    let mut urls = Vec::new();
    for el in doc.select(&sel) {
        if let Some(src) = el
            .value()
            .attr("src")
            .or_else(|| el.value().attr("data-src"))
        {
            let resolved = resolve_url(base_url, src);
            if !resolved.is_empty() && !urls.contains(&resolved) {
                urls.push(resolved);
            }
        }
    }
    Ok(urls)
}

pub fn parse_jikan_response(json_text: &str, now_epoch: i64) -> Result<Vec<AnimeSummary>, ReanimeError> {
    let root: Value = serde_json::from_str(json_text)
        .map_err(|e| ReanimeError::Serialization { msg: e.to_string() })?;
    let data = root
        .get("data")
        .and_then(|v| v.as_array())
        .ok_or_else(|| ReanimeError::Serialization {
            msg: "Missing 'data' array in response".into(),
        })?;

    let mut out = Vec::with_capacity(data.len());
    for item in data {
        let id = item
            .get("mal_id")
            .map(|v| v.to_string())
            .unwrap_or_default();
        let title = item
            .get("title")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        if id.is_empty() || title.is_empty() {
            continue;
        }
        let cover_url = item
            .pointer("/images/jpg/large_image_url")
            .or_else(|| item.pointer("/images/jpg/image_url"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let status = item
            .get("status")
            .and_then(|v| v.as_str())
            .unwrap_or("unknown")
            .to_string();
        let episode_count = item
            .get("episodes")
            .and_then(|v| v.as_u64())
            .unwrap_or(0) as u32;
        let rating = item
            .get("score")
            .and_then(|v| v.as_f64())
            .map(|v| v as f32);
        out.push(AnimeSummary {
            id,
            title,
            cover_url,
            status,
            episode_count,
            rating,
            updated_at: now_epoch,
        });
    }
    Ok(out)
}
