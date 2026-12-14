# Vendored launcher tools

These folders are copies of the upstream projects, kept here so the launcher does not
depend on a remote checkout at build time. All three are MIT licensed; each folder keeps
its own `LICENSE` file.

| Folder | Upstream | Commit |
| --- | --- | --- |
| `minecraft-server-pinger/` | https://github.com/nuriofernandez/minecraft-server-pinger | `96736a1` |
| `wispcraft-injector/` | https://github.com/DhyeyBG/wispcraft-injector | `d4c1820` |
| `mcpe-skin-fetcher/` | https://github.com/qing762/mcpe-skin-fetcher | `e075d70` |

## How the launcher uses them

- **Player head.** The pre-game page uses the custom skin saved in the game profile
  first, then reads the saved Eaglercraft username from `_eaglercraftX.username` and calls
  the same Geyser API flow as `mcpe-skin-fetcher` (`/v2/xbox/xuid/<name>` then
  `/v2/skin/<xuid>`). It shows the head from `textures.minecraft.net`; when the name has
  no Bedrock skin it asks `mc-heads.net/skin/<name>` for a Java skin. A default pixel head
  is the last fallback. The Python source is kept as the reference.
- **Servers.** The Java `minecraft-server-pinger` uses a TCP socket, which a browser
  page cannot open. The Servers page and the sidebar ask `api.mcstatus.io` for the same
  Java server status data. The vendored pinger is for a future native or server-side
  server list, not for the browser page.
- **Wispcraft.** `wispcraft-injector` is an optional tool page. It adds WISP to a copy of
  an Eaglercraft HTML file so the copy can use a WISP proxy. WISP handles the sign-in;
  Wispcraft is not a VBV account system. `patch_pregame_launcher.py` copies its
  `index.html`, `LICENSE` and `README.md` into
  `target_teavm/src/web/vbv-tools/wispcraft/`. The Settings row is always shown; its
  button is disabled when that page is missing. The bundled tool page says 1.8/1.12, so
  test it against a 26.2 build before relying on the link.

Do not edit the vendored files. Update them from the upstream commit and refresh the
hashes above.
