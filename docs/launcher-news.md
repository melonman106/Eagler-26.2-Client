# Launcher news

The pre-game launcher reads a JSON feed and shows its items in the **News** section of the right sidebar. The
built-in tip stays in place until a feed loads and when a feed fails; it also stays when news is turned off.

## Posting news

Edit `launcher-news.json` at the root of this repository. The launcher loads it by default from:

```
https://raw.githubusercontent.com/melonman106/Eagler-26.2-Client/main/launcher-news.json
```

After a commit on `main`, reload the launcher to see the change. The raw GitHub file is not cached by the build
and needs no site redeploy. If the repository or default branch moves, pass another URL with `?news=` or set
`window.VBV_LAUNCHER_NEWS_URL` before the launcher script runs.

```json
{
  "version": 1,
  "updated": "2026-12-19",
  "items": [
    {
      "id": "2026-12-19-example",
      "title": "A new update is ready",
      "body": "Short plain text shown under the title.",
      "date": "2026-12-19",
      "tag": "Update",
      "url": "https://github.com/melonman106/Eagler-26.2-Client",
      "image": "https://example.com/news.png"
    }
  ]
}
```

| Field | Required | Notes |
| --- | --- | --- |
| `title` | yes, unless `body` is set | Plain text, up to 120 characters. Defaults to `Launcher news`. |
| `body` | yes, unless `title` is set | Plain text, up to 600 characters. Line breaks become spaces. |
| `id` | no | Plain text identifier, up to 80 characters. Not shown. |
| `date` | no | Plain text, up to 40 characters. Shown after the tag. |
| `tag` | no | Short label such as `Update` or `Guide`, up to 24 characters. |
| `url` | no | An `http://` or `https://` link. When set, the title becomes a link that opens in a new tab. |
| `image` | no | An `http://` or `https://` image URL. It fills the card's art area; the cube is shown if it fails to load. |

The top level may also be a plain array of items, or one item object. Up to 20 items are read. Items show in
the order given; use the `<` and `>` buttons under the card to move between them.

All feed text is inserted with `textContent`, never as HTML. Links and images accept only `http:` and `https:`
URLs, and an item with no valid title or body is skipped.

## URL options

- `?news=off` (also `none`, `0`, `false`) skips the feed and keeps the built-in tip.
- `?news=<url>` loads a different feed. An `http://` or `https://` URL works; a simple relative path such as
  `launcher-news.json` also works for local testing.
- `window.VBV_LAUNCHER_NEWS_URL = "https://..."` overrides the default URL when it is set before the launcher
  script loads.

## JavaScript API

The page exposes `window.VBVLauncherNews` after the launcher starts:

| Call | What it does |
| --- | --- |
| `VBVLauncherNews.defaultUrl` | The built-in feed URL. |
| `VBVLauncherNews.url()` | The URL the next `load()` will use (empty when `?news=off`). |
| `VBVLauncherNews.load()` | Fetch and show the current URL; returns a promise of the shown items. |
| `VBVLauncherNews.reload(url)` | Fetch and show `url` (or the current URL); returns a promise of the shown items. |
| `VBVLauncherNews.setItems(array)` | Show items from an array or feed object without fetching. |
| `VBVLauncherNews.items()` | A copy of the items currently loaded. |

A failed fetch or an empty feed leaves the built-in tip (or the last loaded items) in place. `setItems([])`
restores the built-in tip.
