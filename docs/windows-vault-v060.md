# BAG Windows local vault and verified updates

## Local privacy

BAG stores new history in a separate encrypted IndexedDB database, using
a random 256-bit key retained **only in the Electron main process**.
On Windows the key's redundant files are wrapped by Electron safeStorage
(DPAPI). Each record is AES-256-GCM with a fresh nonce and authenticated
record identifier; keyed storage IDs are opaque instead of exposing chat
IDs as database keys. Credentials are likewise written only with OS
protection. New plaintext and weak machine/user-name-derived fallback
writes have been removed. Linux requires a real keyring; the insecure
Electron `basic_text` backend is refused.

On first upgraded launch the old IndexedDB is copied one record at a time
into the new store, each message page verified and attachment independently
length/SHA-256 checked in encrypted 256 KiB chunks. The completion marker
is committed with strict IndexedDB durability *after* verification; only
then is the legacy database retired. A crash during migration keeps the
original and repeats the copy. A changed legacy DB after migration is not
silently deleted. If the OS key cannot be opened, storage fails closed:
do not re-register/wipe unless the owner knowingly accepts loss of local
history. Device linking from another authorized device remains available
as a separate account recovery workflow.

Old P1/R1 device credential records are read solely for backward migration.
New primary/backup credentials use DPAPI and a monotonic generation;
interrupted writes recover the newest verified copy. Losing one key file
does not lose history if the other protected copy remains. Losing the
Windows user profile/DPAPI master key can make both unreadable. No weak
recovery key is generated to bypass this: keep another linked device and
the Windows profile/recovery material backed up safely. The encrypted
history key and encrypted database must be restored together.

Attachments up to 100 MiB use authenticated encrypted chunks, a strict
transaction for completed manifest publication, an independent incremental
SHA-256 check, bounded resumable staged chunks and a 512 MiB temporary
staging quota. The durable message callback returns success only after
an IndexedDB strict read/write transaction completes. No secret/content
console or persistent log line is created by vault/storage IPC. Existing
operational logs contain only fixed diagnostic events going forward.

## What encryption does not promise

DPAPI usually binds encryption to the same Windows user credentials and
machine. It does not protect against malware running under that Windows
account, somebody using the unlocked running BAG, screenshots, OS paging
or decrypted memory, nor against the owner's deliberate export. Opening or
saving a file explicitly produces plaintext accessible to other programs;
treat exported files as normal local files. Deleting the old IndexedDB
does not guarantee physical secure erasure of SSD blocks, backups or
system snapshots. Protect Windows login and use full-disk encryption
where available. Do not claim historical plaintext remnants are forensically
erased.

## Updates

The update check uses only the official repository release API, stable
`win-vX.Y.Z` tags and the exact versioned BAG Setup/Portable Windows asset.
It requires GitHub's SHA-256 digest and declared size. Download stays
HTTPS on the exact GitHub asset and approved GitHub release-asset hosts;
the downloaded file is streamed to a temporary file and renamed to the
user-selected destination only after its size and digest match.
The application opens the destination folder; it never automatically runs
an installer, disables SmartScreen or claims that SHA-256 is malware scanning.
A digest verifies the published GitHub artifact, not publisher identity
or Authenticode signing. If the digest is unavailable or a redirect,
size or hash fails, no unverified update is offered.

## Primary references

- Electron safeStorage: https://www.electronjs.org/docs/latest/api/safe-storage
- Electron security / validating IPC sender: https://www.electronjs.org/docs/latest/tutorial/security/
- Microsoft DPAPI CryptProtectData: https://learn.microsoft.com/windows/win32/api/dpapi/nf-dpapi-cryptprotectdata
- GitHub release asset digest: https://docs.github.com/en/rest/releases/assets?apiVersion=2022-11-28

CI exercises fake-OS unit cases, real Chromium IndexedDB using an ephemeral
Linux keyring and, on Windows runners, DPAPI in two Electron processes.
Real device behavior and forensic erasure are not implied by unit tests.
