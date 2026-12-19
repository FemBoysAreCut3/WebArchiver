# WebArchiver

Save entire websites the way archive.org does: as timestamped snapshots, as WARC files, as an offline folder you can open directly, and in a local Wayback-style viewer. You can also download existing snapshots straight from the Wayback Machine.

WebArchiver is a single Java jar with a GUI and a full command line. It needs no browser bundled inside: when a page needs JavaScript or sits behind bot protection, it uses the Chromium-based browser you already have installed.

---

## Features

**Live capture**
- Fast HTTP first. Pages are fetched directly and only handed to a browser when they actually need it.
- Automatic browser fallback for JavaScript-heavy sites (React, Vue, Next.js, …) through the Chrome DevTools Protocol.
- Uses your installed browser: Chrome, Chromium, Edge, Brave, Vivaldi, Opera, Thorium (including Flatpak and Snap installs).
- Headless by default, visible on demand. If bot protection shows up, a visible window opens so you can solve the check yourself, and the capture continues afterwards.
- Records every response the browser loads, plus the fully rendered DOM of each page.
- Finds assets other tools miss: `srcset`, `data-src`, `poster`, CSS `url()` and `@import`, URLs inside inline JSON and JavaScript strings, root-relative asset paths.
- Scrolls pages to trigger lazy loading.
- Crawl controls: link depth, page limit, delay, subdomains, stay below start path, include/exclude regex, `robots.txt`.
- Skips trackers and analytics by default (editable list).
- Custom user agent, extra headers, Netscape `cookies.txt` import.

**Archive formats**
- **Timestamped snapshots.** Every run is its own snapshot, so several versions of a site sit side by side.
- **WARC 1.1** with request, response, rendered-DOM and metadata records (gzip per record).
- **CDX index** per snapshot, in the same format the Wayback Machine uses.
- **Offline folder** with rewritten links. Open `mirror/index.html` straight from disk.

**Viewer**
- Local web server that replays your archive like the Wayback Machine.
- Snapshot overview, capture calendar per URL, URL search and prefix listing (`example.com/*`).
- Serves the closest capture in time, with fuzzy matching for query strings and `index.html` variants.
- Replays pages with their JavaScript: `fetch`, XHR, dynamic `src`/`href` and history changes are redirected into the archive.
- Switch between the **original** response and the **rendered** DOM.
- Small floating banner with capture date, captures list and a link to the live site.
- Range requests, so archived audio and video can seek.

**Wayback Machine downloader**
- Downloads snapshots from web.archive.org via the CDX API, inspired by [wayback-machine-downloader](https://github.com/StrawberryMaster/wayback-machine-downloader).
- Raw original files (`id_`), or Wayback-rewritten files if you want them.
- Time range, all timestamps, snapshot-at, exact URL, whole domain, only/exclude filters (text or `/regex/i`).
- Page requisites, recursive subdomain discovery, redirects and error pages on request.
- Concurrency, retries with backoff, `Retry-After` handling, delay between downloads.
- Resume an interrupted download, or list the files as JSON without downloading.
- Downloads are stored in the same archive format, so they show up in the viewer with their original archive.org timestamps.

---

## Requirements

- **Java 25** or newer
- **Optional:** a Chromium-based browser for JavaScript pages and bot protection. Without one, WebArchiver works in HTTP-only mode.

Firefox is not supported as a capture browser, because Firefox no longer supports the Chrome DevTools Protocol.

---

## Getting started

Download `WebArchiver.jar` from the releases and start it:

```
java -jar WebArchiver.jar
```

Without arguments the GUI opens. It has four tabs:

| Tab | What it does |
|---|---|
| **Capture** | Save a live website |
| **Wayback Machine** | Download snapshots from archive.org |
| **Archive** | Browse your snapshots, open them in the viewer or as an offline folder, rebuild offline folders |
| **Settings** | Archive folder, browser, user agent, extra headers, exclude list |

The archive folder defaults to `~/WebArchiver`.

---

## Command line

```
java -jar WebArchiver.jar capture <url> [options]   save a live website
java -jar WebArchiver.jar wayback <url> [options]   download from the Wayback Machine
java -jar WebArchiver.jar serve [options]           start the archive viewer
java -jar WebArchiver.jar mirror <snapshot-dir>     rebuild the offline folder of a snapshot
java -jar WebArchiver.jar list [options]            list snapshots in the archive
java -jar WebArchiver.jar browsers                  list detected browsers
java -jar WebArchiver.jar --help                    show all options
```

### Examples

```bash
# Save a site, 3 links deep
java -jar WebArchiver.jar capture https://example.com -d archive --depth 3

# Always use the browser and keep its window visible
java -jar WebArchiver.jar capture https://example.com --mode browser --browser-mode visible

# Only the start page, no crawling
java -jar WebArchiver.jar capture https://example.com --depth 0

# Download the newest Wayback version of every file between 2008 and 2012
java -jar WebArchiver.jar wayback example.com -f 2008 -t 2012 -d archive

# Every version, one folder per timestamp
java -jar WebArchiver.jar wayback example.com -s -d archive

# Only list what would be downloaded
java -jar WebArchiver.jar wayback example.com -l

# Open the viewer
java -jar WebArchiver.jar serve -d archive --open
```

### Capture options

| Option | Description |
|---|---|
| `-d, --directory DIR` | Archive folder (default `./archive`) |
| `--mode auto\|http\|browser` | `auto` uses HTTP and switches to the browser when needed (default) |
| `--browser-mode auto\|headless\|visible` | `auto` runs headless and opens a window on bot protection (default) |
| `--browser PATH` | Browser executable |
| `--depth N` | Link depth (default 2) |
| `--max-pages N` | Page limit (default 200) |
| `--delay MS` | Pause between pages (default 500) |
| `--wait MS` | Extra wait after a page has loaded |
| `--no-scroll` | Don't scroll pages for lazy loading |
| `--subdomains` | Follow links to subdomains |
| `--stay-under-path` | Only pages below the start path |
| `--ignore-robots` | Ignore `robots.txt` |
| `--include REGEX` | Only pages matching (repeatable) |
| `--exclude REGEX` | Skip URLs matching (repeatable) |
| `--no-default-excludes` | Don't skip trackers and analytics |
| `--user-agent UA` | Custom user agent |
| `--header "Name: Value"` | Extra request header (repeatable) |
| `--cookies FILE` | Netscape `cookies.txt` |
| `--threads N` | Parallel asset downloads (default 4) |
| `--no-mirror` | Don't build the offline folder |
| `--no-warc` | Don't keep the WARC file |
| `--strip-scripts` | Remove scripts from the offline folder |

### Wayback options

| Option | Description |
|---|---|
| `-d, --directory DIR` | Archive folder (default `./archive`) |
| `-s, --all-timestamps` | Download every version, one folder per timestamp |
| `-f, --from TS` / `-t, --to TS` | Time range, e.g. `2006` or `20060716231334` |
| `--snapshot-at TS` | Newest version at or before `TS` for each file |
| `-e, --exact-url` | Only the exact URL |
| `-r, --rewritten` | Wayback-rewritten files instead of originals |
| `--subdomains` | Query the whole domain including subdomains |
| `--recursive-subdomains` | Discover subdomains in downloaded files |
| `--subdomain-depth N` | Discovery rounds (default 1) |
| `--page-requisites` | Fetch assets referenced by downloaded pages |
| `-o, --only FILTER` | Only URLs containing `FILTER` or matching `/regex/` |
| `-x, --exclude FILTER` | Skip URLs containing `FILTER` or matching `/regex/` |
| `-a, --all` | Include redirects and error pages |
| `--keep-duplicates` | Disable digest collapsing |
| `-c, --concurrency N` | Parallel downloads (default 1) |
| `--retry N` | Retries per file (default 3) |
| `--delay SECONDS` | Pause between downloads |
| `-p, --maximum-snapshot N` | Maximum CDX pages (default 100) |
| `-l, --list` | Print the file list as JSON, download nothing |
| `--resume` / `--reset` / `--keep` | Resume, discard or keep the saved state |
| `--no-mirror` / `--no-warc` / `--strip-scripts` | Same as for capture |

### Viewer options

| Option | Description |
|---|---|
| `-d, --directory DIR` | Archive folder (default `./archive`) |
| `--port N` | Port (default 8090) |
| `--open` | Open in the default browser |

The viewer only listens on `127.0.0.1`.

---

## Archive layout

```
archive/
└── example.com/
    ├── 20261219033508/          live capture
    │   ├── capture.warc.gz
    │   ├── index.cdx
    │   ├── snapshot.json
    │   └── mirror/
    │       ├── index.html       open this
    │       └── example.com/...
    └── wayback-20261219041200/  Wayback Machine download
        └── ...
```

`capture.warc.gz` and `index.cdx` work with other WARC tools such as pywb or ReplayWeb.page.

---

## How it works

1. Each page is first fetched over plain HTTP with a regular browser user agent.
2. If the response is bot protection, or the HTML is an empty JavaScript shell, WebArchiver starts your browser with a temporary profile and controls it over the DevTools Protocol.
3. The browser loads the page, waits until the network is idle, scrolls to trigger lazy loading, and every response it receives is recorded together with the rendered DOM.
4. Assets the browser didn't load (other `srcset` sizes, fonts, files referenced in CSS, JSON or scripts) are fetched afterwards.
5. Everything goes into the WARC file and the CDX index. The offline folder is built from them, with links rewritten to local paths.
6. The viewer reads WARC and CDX directly and rewrites pages on the fly, much like the Wayback Machine.

---

## Limitations

- Pages that depend heavily on JavaScript work fully in the viewer. In the offline folder they show their rendered state, but scripts that load data from a server can't run from `file://`.
- Single-page apps that read `location` directly may behave differently during replay than on the live site.
- Logins work through cookies or headers, not by signing in inside WebArchiver.

---

## Building from source

```bash
mvn package
```

The runnable jar ends up in `target/WebArchiver.jar`.

---

## Responsible use

Only archive websites you are allowed to copy. Respect the site's terms, keep the delay between requests reasonable, and leave `robots.txt` enabled unless you have permission to ignore it.
