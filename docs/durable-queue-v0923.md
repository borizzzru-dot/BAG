# Durable BAG queue, SQLite migration and rollback (14 days)

## Runtime and on-disk contract

Production now requires **Node 22.13 or newer** with the built-in `node:sqlite`
(`node -e 'require("node:sqlite")'`). CI uses the Node 22 LTS line. No native npm
module or system SQLite install is needed; the only npm runtime dependency
remains the lockfile-pinned `ws`. Use an official, SHA/signature-verified,
side-by-side Node runtime and systemd override for BAG; do not replace the
global Node used by other services. `install.sh` accepts
`BAG_NODE_BIN=/absolute/path/to/bin/node` and exits before modifying the
deployment if the runtime is unsuitable. Docker uses Node 22.

The existing `PENDING_FILE` (default `USERS_FILE + '.pending'`) remains an
untouched 0600 source backup. New files are `.pending.sqlite3` and
`.pending.sqlite.key` beside it, plus SQLite WAL/SHM sidecars. The private
32-byte AES-GCM key is essential to restoring the queue. Use the existing
private data directory and BAG service account, not a world-readable mount.
The database contains existing routing keys, IDs, timestamps, types and
sizes as private metadata (the server already sees these), and **authenticated
encrypted envelopes**. Modern client E2EE material is never decrypted by
the server: the at-rest wrapper adds another layer. Legacy plaintext
compatible relay frames are preserved, but encrypted on disk; this does
not upgrade an old plaintext sender to E2EE. No fields, key or message
content are logged, and no database/export endpoint exists.

Queue writes use WAL + synchronous FULL. The acceptance response occurs
only after a transactional commit, including all newly accepted linked-device
items; a storage failure rolls back the transaction. Stable delivery IDs,
recipient durable ACK, old Windows transport ACK, wake, replay, downgrade
and chunked attachment protocols are unchanged. ACK cleanup is batched at
250ms, bounded to 4096 metadata entries; a crash before cleanup can replay
already committed recipient deliveries, never silently lose them. Per-device
limits remain 300 entries/22 MiB, global payload limit 128 MiB (configurable
downwards), global row limit 50,000, 256 MiB free-disk floor, 8MiB SQLite cache.
Payloads are decrypted individually during delivery, not loaded as a queue
snapshot. Expiration is **14 days** for pending msg/ack/vote/sync; call offers
still expire in **45 seconds**. Both deferred attachment and completed large
transfer retention are **14 days**; incomplete uploads remain 2h. A sender's
fresh accepted manifest/retry renews its immutable body lease before queue
acceptance, subject to existing ACL, rate and disk quotas. The sender should
still retain originals; quotas can reject files rather than silently evict.

## Deploy safely

1. Stage and test the exact commit with the verified Node 22 runtime, including
   `npm ci --omit=dev`, `npm test`, and desktop integration against a disposable
   test database. Never run tests against live user files.
2. Stop `bag.service` for the maintenance window; confirm no other process
   writes the BAG data. Take a private, root-controlled backup of users,
   old .pending queue, .files, .large, KLIPY config/access, and other existing
   service state; save old source and ExecStart. Record counts/hashes only,
   never dump queue data or secrets. Check disk space (reserve ample room for
   original + database + WAL; migration requires at least 256 MiB plus source).
3. Point only BAG's systemd ExecStart at the verified side-by-side Node,
   stage all new server modules, and run migration/start as the existing
   BAG service user with private directory ownership. Default backend is
   SQLite. Node 18 will fail closed rather than silently continue on stale JSON.
4. Startup incrementally parses the legacy JSON (one bounded envelope in
   memory), encrypts/imports every row inside one transaction, verifies
   count and byte sum, stores the original source SHA and key-check, then
   checkpoints WAL and quick-checks integrity. The original JSON is never
   overwritten or removed. Malformed/oversize/duplicate data, wrong/missing
   key, insufficient disk or a failed transaction stops startup without
   replacing accepted data with an empty queue. A restart before the
   migration marker commits resumes import; after commit the marker prevents
   re-importing stale backup rows. No plaintext snapshot is produced at startup.
5. Check service active + /health, private file modes and current queue counts,
   and a disposable Android↔Windows exchange, durable/offline reconnect and
   push behavior if available. Preserve the database, key, and WAL/SHM together
   when backing up a running service using an appropriate SQLite backup or
   stop it before copying. Don't copy only the main DB while writers run.

## Rollback without losing newly accepted messages

**Never restart the old binary against the original legacy JSON** after the
SQLite service has accepted any messages. It is a migration-time backup,
not the live queue. This could lose new messages or replay removed ones.

Stop BAG, preserve current DB/key and sidecars plus original backup. From the
verified new runtime run `node export-pending.js --offline /var/lib/bag/users.json.pending /private/path/new-pending-export.json`.
It writes a newly named 0600, fsynced file, verifies its SHA and reports
only count; unexpired current items are restored in original JSON format.
The export is sensitive (old legacy plaintext-compatible envelopes can be
plain there by necessity). Never send or log it. Archive SQLite DB, WAL,
SHM and key **together**, archive the original JSON, and atomically put the
verified export at the configured PENDING_FILE with BAG owner/0600 mode.
Start the current compatible server code with explicit
`BAG_QUEUE_BACKEND=json` if storage rollback is necessary; it retains
the new 14-day TTL. That explicit mode refuses to start if a SQLite DB still
exists at the configured path. Reverting to an older binary with a 3-day TTL
may discard 4–14-day unacknowledged items; do not do so without reconciling
retention first. If the database/key is corrupted, retain all artifacts and
restore a consistent backup; do not automatically fall back to old JSON.
`BAG_QUEUE_BACKEND=json` is an operator rollback/pre-migration test mode,
not the recommended production configuration.
