# What encryption protects

Feyrel Calendar works offline. If you connect a sync provider, the app encrypts calendar content before uploading it. If you export an ICS file, anyone who can read the file can read its events. The protocol and implementation have not had an independent security audit.

## On the phone

The app trusts Android, the running app and your unlocked device. Room stores calendar data in app-private SQLite files without a separate database password. Someone with access to the unlocked app, a compromised operating system or a readable copy of those files could see your events.

- Android Keystore protects the key used to encrypt saved connection secrets and the vault data key. These let background sync run without asking for the passphrase each time. Server URLs, account names and remote paths can remain in app state.
- Notification previews can reveal event details. The lock-screen privacy setting requests a generic public notification. Check the device's notification settings as well.
- The [manifest](../app/src/main/AndroidManifest.xml) disables Android backup and provides exclusion rules for databases, preferences and files. The app uses its own calendars and does not request Android calendar permissions.
- Launcher aliases open MainActivity. It also handles the Dropbox browser redirect. Dropbox uses OAuth with PKCE. The app key in Gradle is a public client identifier. Nextcloud uses Login Flow v2. Release network configuration disallows cleartext HTTP.

## At the storage provider

Dropbox, Nextcloud and WebDAV servers can observe the account, IP address, connection times, storage paths, object counts and sizes. The vault descriptor exposes key derivation parameters, salt, vault identifier, wrapped key and verifier. A provider with a copy can try passphrase guesses offline. Choose a long, unique passphrase and keep a separate record of it. There is no recovery service.

The provider can deny access, delete objects or present stale data. Clients check the vault ID, index epoch and per-device sequence numbers against locally retained state. These checks detect some rollbacks. A new installation lacks that history, and a server can withhold changes or show different histories to different clients. Conditional writes help coordinate concurrent edits. They do not prove that the server always returns the latest data. Keep independent backups.

## File formats

| File | Contents and limits |
| --- | --- |
| `vault.json` | Versioned vault descriptor. Argon2id defaults to 32 MiB of memory, three iterations and one lane. The passphrase-derived key protects a random data key. |
| `index.enc`, batches and snapshots | Binary `FCC1` envelopes with a version byte, 12-byte random nonce and AES-256-GCM ciphertext with a 16-byte tag. Plaintext is limited to 16 MiB per envelope. |
| `.fcb` | Encrypted `FCB1` JSON container with its own vault descriptor and Base64-encoded payload. The app reads up to 24 MiB for the container and limits decoded backup data to 16 MiB. |
| Legacy JSON | Plaintext import only, up to 16 MiB of backup data. |
| `.ics` | Plaintext import and export. Imports are limited to 10 MiB. Only share files with intended recipients. |

HKDF-SHA256 separates keys by purpose. Associated data binds each envelope to the format, namespace, vault, purpose and object path. Authentication fails if an encrypted object is substituted at another path. A valid older copy at the same path still needs the rollback checks described above.

The [crypto module](../core-crypto/src/main/kotlin/org/feyrel/calendar/crypto/) implements the formats. The [sync engine](../core-sync/src/main/kotlin/org/feyrel/calendar/sync/EncryptedSyncEngine.kt) handles index updates and rollback checks. To report a vulnerability, follow the [private reporting instructions](../SECURITY.md).
