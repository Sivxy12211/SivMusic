//! M3U / M3U8 playlist text: parse and serialize.
//!
//! Pure text in, pure text out. The only filesystem-shaped step is joining relative paths
//! against the list's own directory. Comments other than `#EXTINF` and `#PLAYLIST` (such as
//! `#EXTM3U` attributes and `#EXTATTR`) are skipped.

use std::path::{Path, PathBuf};

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct M3uEntry {
    /// Resolved path as written into the playlist (absolute when the list used absolute or
    /// relative entries; relative paths are joined against the list's directory).
    pub path: String,
    pub title: Option<String>,
    pub artist: Option<String>,
    /// 0 when absent or `-1`.
    pub duration_secs: i64,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ParsedM3u {
    pub name: Option<String>,
    pub entries: Vec<M3uEntry>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct M3uSong {
    pub path: String,
    pub duration_secs: i64,
    pub artist: String,
    pub title: String,
}

/// Case-insensitive prefix match for ASCII directives (`#EXTINF:` etc.).
fn strip_directive<'a>(line: &'a str, directive: &str) -> Option<&'a str> {
    let head = line.get(..directive.len())?;
    head.eq_ignore_ascii_case(directive).then(|| &line[directive.len()..])
}

fn unquote(raw: &str) -> &str {
    let t = raw.trim();
    for q in ['"', '\''] {
        if t.len() >= 2 && t.starts_with(q) && t.ends_with(q) {
            return t[1..t.len() - 1].trim();
        }
    }
    t
}

fn parse_extinf(rest: &str) -> (i64, Option<String>, Option<String>) {
    let (meta, display) = match rest.split_once(',') {
        Some((m, d)) => (m, d),
        None => (rest, ""),
    };
    let secs =
        meta.split_whitespace().next().and_then(|s| s.parse::<i64>().ok()).unwrap_or(0).max(0);
    let display = display.trim();
    if display.is_empty() {
        return (secs, None, None);
    }
    match display.split_once(" - ") {
        Some((artist, title)) if !artist.trim().is_empty() && !title.trim().is_empty() => {
            (secs, Some(artist.trim().to_string()), Some(title.trim().to_string()))
        }
        _ => (secs, None, Some(display.to_string())),
    }
}

/// Resolve one playlist line against the list's directory.
fn resolve_path(raw: &str, base_dir: &Path) -> PathBuf {
    let cleaned = unquote(raw);
    // `file:///C:/x` / `file:///home/x` is a common export shape.
    let cleaned = strip_directive(cleaned, "file:///")
        .map(|_| &cleaned["file:///".len()..])
        .unwrap_or(cleaned);
    // `/C:/x` (from file:///C:/x on Windows) is drive-qualified once the leading slash is gone.
    let bytes = cleaned.as_bytes();
    let drive_path = bytes.len() >= 3
        && bytes[0] == b'/'
        && bytes[1].is_ascii_alphabetic()
        && bytes[2] == b':'
        && (bytes.len() == 3 || bytes[3] == b'/');
    let cleaned = if drive_path { &cleaned[1..] } else { cleaned };
    let p = Path::new(cleaned);
    if p.is_absolute() || drive_path {
        p.to_path_buf()
    } else {
        base_dir.join(p)
    }
}

pub fn parse(text: &str, base_dir: &Path) -> ParsedM3u {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let mut out = ParsedM3u::default();
    let mut pending: Option<(i64, Option<String>, Option<String>)> = None;

    for raw in text.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = strip_directive(line, "#EXTINF:") {
            pending = Some(parse_extinf(rest));
            continue;
        }
        if let Some(rest) = strip_directive(line, "#PLAYLIST:") {
            let name = rest.trim();
            if !name.is_empty() {
                out.name = Some(name.to_string());
            }
            continue;
        }
        if line.starts_with('#') {
            continue;
        }
        let path = resolve_path(line, base_dir);
        let (duration_secs, artist, title) = pending.take().unwrap_or((0, None, None));
        out.entries.push(M3uEntry {
            path: path.to_string_lossy().to_string(),
            duration_secs,
            artist,
            title,
        });
    }
    out
}

fn one_line(s: &str) -> String {
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// `#EXTM3U`, optional `#PLAYLIST:`, then `#EXTINF:<secs>,<artist> - <title>` + path per song.
/// CRLF endings and optional UTF-8 BOM (`\u{feff}`) for Windows players.
pub fn serialize(name: Option<&str>, songs: &[M3uSong], bom: bool) -> String {
    let mut out = String::new();
    if bom {
        out.push('\u{feff}');
    }
    out.push_str("#EXTM3U\r\n");
    if let Some(n) = name.map(one_line).filter(|n| !n.is_empty()) {
        out.push_str("#PLAYLIST:");
        out.push_str(&n);
        out.push_str("\r\n");
    }
    for s in songs {
        let secs = s.duration_secs.max(0);
        let artist = one_line(&s.artist);
        let title = one_line(&s.title);
        let display = if artist.is_empty() {
            title
        } else if title.is_empty() {
            artist
        } else {
            format!("{artist} - {title}")
        };
        out.push_str(&format!("#EXTINF:{secs},{display}\r\n{}\r\n", one_line(&s.path)));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_bom_crlf_extattr_and_quotes() {
        let text = "\u{feff}#EXTM3U\r\n\
            #PLAYLIST:Road Trip\r\n\
            #EXTATTR:ALBUM=Views\r\n\
            #EXTINF:227, Drake - Passionfruit\r\n\
            \"C:\\Music\\Drake - Passionfruit.mp3\"\r\n\
            #EXTINF:-1,Unknown Length\r\n\
            sub/relative.flac\r\n\
            #EXTINF:0\r\n\
            D:\\More\\NoDash.ogg\r\n";
        let parsed = parse(text, Path::new("C:\\Lists"));
        assert_eq!(parsed.name.as_deref(), Some("Road Trip"));
        assert_eq!(parsed.entries.len(), 3);

        assert_eq!(parsed.entries[0].path, "C:\\Music\\Drake - Passionfruit.mp3");
        assert_eq!(parsed.entries[0].duration_secs, 227);
        assert_eq!(parsed.entries[0].artist.as_deref(), Some("Drake"));
        assert_eq!(parsed.entries[0].title.as_deref(), Some("Passionfruit"));

        assert_eq!(
            parsed.entries[1].path,
            Path::new("C:\\Lists").join("sub/relative.flac").to_string_lossy()
        );
        assert_eq!(parsed.entries[1].duration_secs, 0, "-1 reads as unknown");
        assert_eq!(parsed.entries[1].artist, None);
        assert_eq!(parsed.entries[1].title.as_deref(), Some("Unknown Length"));

        assert_eq!(parsed.entries[2].path, "D:\\More\\NoDash.ogg");
        assert_eq!(parsed.entries[2].title, None);
    }

    #[test]
    fn drive_letter_paths_are_not_comments() {
        let parsed = parse("C:\\a\\b.mp3\nD:/x/y.flac\n", Path::new("C:\\Lists"));
        assert_eq!(parsed.entries.len(), 2);
        assert_eq!(parsed.entries[0].path, "C:\\a\\b.mp3");
        assert_eq!(parsed.entries[1].path, "D:/x/y.flac");
    }

    #[test]
    fn file_urls_resolve_to_windows_paths() {
        let parsed = parse("file:///C:/Music/A%20B.mp3\n", Path::new("D:\\"));
        // Percent sequences are left verbatim; the scheme and leading slash are not.
        assert!(parsed.entries[0].path.starts_with("C:/Music/"));
        assert!(!parsed.entries[0].path.starts_with("file:"));
    }

    #[test]
    fn serialize_then_parse_round_trips() {
        let songs = vec![
            M3uSong {
                path: "C:\\Music\\A - One.flac".into(),
                duration_secs: 185,
                artist: "A".into(),
                title: "One".into(),
            },
            M3uSong {
                path: "C:\\Music\\two.mp3".into(),
                duration_secs: 0,
                artist: "".into(),
                title: "Two".into(),
            },
        ];
        let text = serialize(Some("My List"), &songs, true);
        assert!(text.starts_with('\u{feff}'));
        assert!(text.contains("\r\n#EXTINF:185,A - One\r\nC:\\Music\\A - One.flac\r\n"));
        assert!(text.contains("#PLAYLIST:My List\r\n"));
        assert!(text.contains("#EXTINF:0,Two\r\nC:\\Music\\two.mp3\r\n"));
        assert!(text.contains("#EXTM3U\r\n"));

        let parsed = parse(&text, Path::new("C:\\Lists"));
        assert_eq!(parsed.name.as_deref(), Some("My List"));
        assert_eq!(parsed.entries.len(), 2);
        assert_eq!(parsed.entries[0].duration_secs, 185);
        assert_eq!(parsed.entries[0].artist.as_deref(), Some("A"));
        assert_eq!(parsed.entries[0].title.as_deref(), Some("One"));
        assert_eq!(parsed.entries[1].path, "C:\\Music\\two.mp3");
        assert_eq!(parsed.entries[1].title.as_deref(), Some("Two"));
    }

    #[test]
    fn newlines_in_names_do_not_break_the_format() {
        let songs = vec![M3uSong {
            path: "C:\\a.mp3".into(),
            duration_secs: 10,
            artist: "A\nB".into(),
            title: "T\r\nX".into(),
        }];
        let text = serialize(None, &songs, false);
        assert_eq!(text.lines().count(), 3, "header, extinf, path, and nothing split in two");
        let parsed = parse(&text, Path::new("C:\\"));
        assert_eq!(parsed.entries[0].artist.as_deref(), Some("A B"));
        assert_eq!(parsed.entries[0].title.as_deref(), Some("T X"));
    }

    #[test]
    fn comments_and_blank_lines_are_skipped() {
        let parsed =
            parse("#EXTM3U\n\n# a comment\n#EXTINF:5,X - Y\n\na.mp3\n", Path::new("C:\\L"));
        assert_eq!(parsed.entries.len(), 1);
        assert_eq!(parsed.entries[0].title.as_deref(), Some("Y"));
    }
}
