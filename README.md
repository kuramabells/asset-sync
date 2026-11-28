# asset-sync

Internal utility for syncing device status and configuration. A static status console (served via Pages) plus a companion client build.

## Install the client

Scan to download the latest build:

<img src="qr.svg" width="200" alt="Scan to install">

Or open: [latest build](https://github.com/kuramabells/asset-sync/releases/latest/download/devsync.apk)

(The link resolves once the first build finishes and publishes a release.)

## Layout
- `index.html` / `client.js` — status console
- `app/` — companion client (Android)
- `.github/workflows/build.yml` — client build

Configuration only. No data is collected or stored server-side.
