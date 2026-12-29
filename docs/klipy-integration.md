# KLIPY integration (Android, opt-in)

This feature is an optional **separate** external GIF catalog, not a replacement for BAG's bundled media. No developer credential is in source code, Gradle variables, CI logs, or the public APK. No provider account was created and no live API calls were made to build/test this integration.

## Activation

1. The developer must obtain an authorized KLIPY application key in the [Partner Panel](https://partner.klipy.com), follow its usage/branding requirements, configure suitable moderation/approved content settings, and request production access if distributing publicly.
2. The holder of that authorized key enters it in the Android GIF panel: **GIF из интернета — KLIPY**. The value is stored per device, encrypted with an Android Keystore AES-GCM key; it is not synchronized or printed. No API request occurs merely because a key is saved. The setup does not bypass provider access controls.
3. Each time the external panel is opened, the user chooses whether to allow direct provider requests. The consent text describes IP, manually submitted query, locale, random per-device provider ID and selection/report events. The ID isn't derived from an account, contact or hardware identity. The user can leave the panel and delete the local key and pseudonym.
4. The user chooses **Найти** or **Популярные**; typing alone sends no network request. Search requests include provider-side `content_filter=high`, `format_filter=gif,jpg`, 16 results per page in the returned order. Additional moderation must be configured in the provider panel. This implementation targets the ordinary non-monetized GIF endpoints; unexpected advertisement or unknown item format causes an explicit error rather than silently suppressing or replacing content.
5. The user can preview a GIF, explicitly send it, or report it using the provided reason list. The selected send event is registered with the official share endpoint before queuing the chat message. On rejected/failed registration nothing is sent; the UI invites retry. No impressions or fake events are generated.

## Delivery, safety and compatibility

- The app keeps KLIPY content in its own grid and reports the provider/title and any supplied textual creator/source attribution. The required search placeholder is "Search KLIPY"; content includes visible "Powered by KLIPY".
- The media URLs are used as returned, without rebuilding signed parameters. Only canonical HTTPS URLs for static.klipy.com, static1.klipy.com and static2.klipy.com on port 443 with a supported extension are accepted. No userinfo or fragments. Redirects are not followed. API traffic uses only api.klipy.com. The API key and random provider customer ID are never added to media requests by BAG.
- No media is downloaded to disk, cached persistently, copied to BAG attachments or re-hosted. Media and query traffic travel directly from the Android device to KLIPY. In-memory rendering is scoped to visible previews; API JSON is capped at 512 KiB, still thumbnails at 512 KiB, selected GIFs at 8 MiB. Up to three media requests are in flight; decode dimensions are bounded. Unsupported or over-limit media retains its position in search results with an unavailable presentation.
- Chat distribution is the normal E2E-encrypted textual reference, with the exact provider URL, title, credit and GIF slug. It does not transmit the API key, search query or BAG's provider/customer IDs as metadata. A recipient never loads or animates a remote GIF until pressing **Загрузить и воспроизвести**; this may expose the recipient IP to the provider. Older clients display readable attribution and the URL as normal text. Expired or removed URLs can fail; the user can decline external requests and continue to use BAG's offline GIF collection.
- Direct chat GIF display is not a license to copy KLIPY content into a local sticker pack, upload it to the chat server, cache it offline or integrate other provider results. Any such custom implementation requires KLIPY's written permission. Provider availability, quotas and access remain under its control. Do not enable production without the proper key and access.
- Report API submits only the selected slug, reason and anonymous provider ID after an explicit user action; no report is sent automatically.
- The existing BAG server protocol, encrypted queue and offline media are unchanged. The registered reference travels as a regular message; no third-party requests originate from the BAG server.

## Verification

`KlipyProtocolTest` uses synthetic fixtures and an in-process OkHttp mock interceptor. It exercises ordered duplicate results, exact URLs/tracking query preservation, invalid host/URL rejection, unsupported variant slot preservation, search/trending query construction, share/report request fields, media bounds and reference fallback. No genuine developer key or provider request is needed for automated tests. Android UI testing without an authorized key must confirm no network calls occur. Live API, quota and provider-account approval require the authorized key and are not claimed by the fixture tests.

## Official references (checked 2026-12-29)

- [Integration requirements](https://docs.klipy.com/integration-requirements)
- [API terms](https://klipy.com/support/api-terms)
- [Getting started and key access](https://docs.klipy.com/getting-started)
- [API attribution](https://docs.klipy.com/attribution)
- [Network domains](https://docs.klipy.com/network-requirements)
- [GIF Search](https://docs.klipy.com/gifs-api/gifs-search-api)
- [GIF Trending](https://docs.klipy.com/gifs-api/gifs-trending-api)
- [GIF Share](https://docs.klipy.com/gifs-api/gifs-share-trigger-api)
- [GIF Report](https://docs.klipy.com/gifs-api/gifs-report-api)
- [Format sizes](https://docs.klipy.com/gifs-api/gifs-format-sizes)

## Managed access for the private BAG group (0.9.17)

The public release includes neither a KLIPY key nor the developer password.
The first-party BAG WebSocket distributes the app key only to authenticated
accounts whose public-key fingerprints match the configured allowlist (owner
plus at most nine other accounts). The managed key is held in the catalog's
memory, and every new catalog opening rechecks access. API calls/media still
flow directly to KLIPY only after the user's consent. A personal manual key
remains an optional fallback.

The developer section requires both the pinned owner account and the
server-verified password. It unlocks for two minutes, with per-connection
session tokens; the owner can view the key and add/remove registered BAG IDs.
Passwords are verified with salted scrypt and rate-limited; no plaintext
password is stored. Provisioned access does NOT make a client API key
unextractable from a compromised or trusted device: if it is disclosed,
rotate it in the provider dashboard. Revoking BAG access stops further
issuance, not use of an already extracted app key.

Operator setup: create a root-owned, service-group-readable directory
`/etc/bag` mode 0750. Use `server/configure-klipy.js` as root, passing
owner ID, users JSON path, private config destination, and service group ID.
Supply exactly two **hidden** stdin lines (app key, developer password), never
command-line credentials. Output is mode 0640. Default config path
`/etc/bag/klipy.json`. The mutable allowlist is private to the server at
`USERS_FILE.klipy-access`; include it in backups. Without valid config only
the explicit personal-key fallback is available. No server-side KLIPY API
request, proxy, media mirror, content cache, or advertising is introduced.
