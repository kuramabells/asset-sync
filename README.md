# asset-sync

Internal utility for syncing device status and configuration. A static status console (served via Pages) plus a companion client build.

## Layout
- `index.html` / `client.js` — status console
- `app/` — companion client (Android)
- `.github/workflows/build.yml` — client build

Configuration only. No data is collected or stored server-side.
