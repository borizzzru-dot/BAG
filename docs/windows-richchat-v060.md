# Windows rich chat parity (v0.6.0 development)

- Protocol: byte-compatible Android Polls.kt (stable original/proposal IDs, deterministic SHA-256 order, legacy integer projection and standard vote/action/sync channels), Android LocationPayload.kt exact three-line payload, GardenPayloads.kt plain article and checklist. No new server dependency. Poll photos are compact data in encrypted metadata, no external images or links. The legacy app cannot display every advanced option, so extended features require current clients.
- Task lists are deliberately text, not fake interactive completion. Location is manual; before fetching provider tiles, a specific dialog discloses the coarse tile area and IP. Opening the exact point externally requires a separate explicit choice. The renderer sends only bounded tile indices using narrow main IPC; URLs are constructed locally, no remote code, cookies or redirects. The local schematic is labeled unloaded, external requests are not made automatically, and an existing Android PNG map is used directly. The resulting map image carries visible attribution when sent. Chromium HTTP cache headers are respected. No bulk/prefetch.
- Multi-select can select the entire message, forward in chronological order only after attachments are loaded, and confirm deletion; delete-for-everyone is offered only for own sent messages. Forwarded polls reset votes and ballots while preserving option definitions.

Primary references checked for implementation:
- [Electron security](https://www.electronjs.org/docs/latest/tutorial/security) — local UI, narrowly scoped IPC, CSP and no remote execution.
- [Electron session](https://www.electronjs.org/docs/latest/api/session) — Chromium network stack, normal HTTP caching.
- [MDN Request cache](https://developer.mozilla.org/en-US/docs/Web/API/Request/cache) and [credentials](https://developer.mozilla.org/en-US/docs/Web/API/Request/credentials) — cache default and omit credentials.
- [MDN SHA-256 digest](https://developer.mozilla.org/en-US/docs/Web/API/Web_Crypto_API/Non-cryptographic_uses_of_subtle_crypto) and [datetime-local](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/input/datetime-local) — deterministic per-user shuffle and local deadline input.
- [OSMF Tile Usage Policy](https://operations.osmfoundation.org/policies/tiles/) — valid identifying user agent, cache, visible attribution and on-demand only. This public service is best-effort; no provider contact/production network test performed.

Tests: Android fixture-derived unit tests, OSM mocked-session no-network tile test, two-window Electron UI regression with isolated local server. No production data or credentials.
