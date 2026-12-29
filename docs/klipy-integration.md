# KLIPY integration (Android, opt-in)

The GIF tab initially opens the optional external KLIPY catalog. BAG’s offline GIF collection and custom creator have a separate **На устройстве** section; their results are never blended with KLIPY. No developer credential is in source code, Gradle variables, CI logs, or the public APK. No provider account was created and no live API calls were made to build/test this integration.

## Activation

1. The developer must obtain an authorized KLIPY application key in the [Partner Panel](https://partner.klipy.com), follow its usage/branding requirements, configure suitable moderation/approved content settings, and request production access if distributing publicly.
2. The holder of that authorized key enters it in the Android GIF panel: **GIF** (online KLIPY section). The value is stored per device, encrypted with an Android Keystore AES-GCM key; it is not synchronized or printed. No API request occurs merely because a key is saved. The setup does not bypass provider access controls.
3. On first use the user explicitly authorizes direct provider requests, including automatic loading of visible incoming/sent GIFs. This permission is stored per account on the device and can be revoked from the GIF tab. The disclosure specifies IP, submitted query, locale, random provider device ID and selection/report events; no account/contacts/chats are sent. No old session consent is migrated. A recipient can grant the same permission from an inert GIF placeholder.
4. A consented, authorized opening requests curated GIF categories from the official Categories API. Category label, query and supplied preview URL remain distinct; legacy category strings use the official demo’s public category artwork path. Selecting a category or submitting the Search KLIPY field requests Search/Trending; typing alone sends no network request. Search requests include provider-side `content_filter=high`, `format_filter=gif,jpg`, 16 results per page in the returned order. Additional moderation must be configured in the provider panel. This implementation targets the ordinary non-monetized GIF endpoints; unexpected advertisement or unknown item format causes an explicit error rather than silently suppressing or replacing content.
5. The two-column staggered result grid displays animated bounded thumbnails when available, otherwise stills, without title/size/link captions. A visible, decoded result tap registers exactly one share event before queuing the reference and closes the picker, with no extra confirmation screen. On failed registration nothing is sent. Long press opens report options. Supplied creator/source credit remains visible as an unobtrusive overlay.

## Delivery, safety and compatibility

- KLIPY content appears in its own grid and inline as animation, with minimal supplied creator/source attribution as required by the API Terms. The search placeholder is "Search KLIPY"; the picker keeps visible provider attribution. No optional watermark or technical metadata card is shown in chat.
- The media URLs are used as returned, without rebuilding signed parameters. Only canonical HTTPS URLs for static.klipy.com, static1.klipy.com and static2.klipy.com on port 443 with a supported extension are accepted for GIFs. Category artwork additionally allows the explicitly documented public api.klipy.com/assets/images/category path, not arbitrary API endpoints. No userinfo or fragments. Redirects are not followed. API traffic uses only api.klipy.com. The API key and random provider customer ID are never added to media requests by BAG.
- No media is downloaded to disk, cached persistently, copied to BAG attachments or re-hosted. Media and query traffic travel directly from the Android device to KLIPY. In-memory rendering is scoped to visible previews; API JSON is capped at 512 KiB, still thumbnails at 512 KiB, selected GIFs at 8 MiB. Up to three media requests are in flight; decode dimensions are bounded. Unsupported or over-limit media retains its position in search results with an unavailable presentation.
- Chat distribution is the normal E2E-encrypted textual reference, with the exact provider URL, title, credit and GIF slug. It does not transmit the API key, search query or BAG's provider/customer IDs as metadata. Without prior explicit consent an incoming GIF is inert; the recipient may choose **Показать GIF** and approve the disclosure. With consent, only visible lifecycle-active GIFs load directly, as inline animation and normal message time/status. Revocation cancels composed requests and restores inert placeholders. Older clients display readable attribution and the URL as normal text. Expired or removed URLs can fail; the user can decline external requests and continue to use BAG's offline GIF collection.
- Direct chat GIF display is not a license to copy KLIPY content into a local sticker pack, upload it to the chat server, cache it offline or integrate other provider results. Any such custom implementation requires KLIPY's written permission. Provider availability, quotas and access remain under its control. Do not enable production without the proper key and access.
- Report API submits only the selected slug, reason and anonymous provider ID after an explicit user action; no report is sent automatically.
- The existing BAG server protocol, encrypted queue and offline media are unchanged. The registered reference travels as a regular message; no third-party requests originate from the BAG server.

## Verification

`KlipyProtocolTest` uses synthetic fixtures and an in-process OkHttp mock interceptor. It exercises ordered duplicate results, exact URLs/tracking query preservation, invalid host/URL rejection, unsupported variant slot preservation, search/trending query construction, share/report request fields, media bounds and reference fallback. No genuine developer key or provider request is needed for automated tests. Android `social` smoke verifies the no-key view and offline-source switch; `klipy` smoke uses a private run-as debug-only synthetic interceptor that never proceeds to a network request. It verifies zero requests before consent, category navigation, one explicit share, changing animated pixels, normal message display and revoke. Release directly compiles a null fixture implementation. Actual live API, quota and provider-account approval remain unverified by fixture tests.

## Official references (checked 2026-12-29)

- [Integration requirements](https://docs.klipy.com/integration-requirements)
- [API terms](https://klipy.com/support/api-terms)
- [Getting started and key access](https://docs.klipy.com/getting-started)
- [API attribution](https://docs.klipy.com/attribution)
- [Network domains](https://docs.klipy.com/network-requirements)
- [GIF Search](https://docs.klipy.com/gifs-api/gifs-search-api)
- [GIF Trending](https://docs.klipy.com/gifs-api/gifs-trending-api)
- [GIF Categories](https://docs.klipy.com/gifs-api/gifs-categories-api)
- [Official Android demo category response mapper](https://github.com/KLIPY-com/klipy-android-demo-app/blob/main/app/src/main/java/com/klipy/demoapp/data/mapper/CategoriesMapper.kt)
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
