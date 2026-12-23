# Backup & data (Settings > Backup & data)

Export everything to a plain ZIP file, or restore from one. The ZIP is not encrypted
on purpose: it is a simple file the user hands to the new install.

## Why a backup is needed

Secrets (API keys, custom request-header values, account tokens, proxy passwords, unlock credentials and the like) are
AES-GCM encrypted with AndroidKeyStore keys, and uninstall invalidates those keys, so raw
files cannot be carried to a differently signed install. Export only works while the old
install is still installed: only it holds the KeyStore keys that can decrypt them.

## Android backup and phone transfer

Data that is not secret (conversations, memories and the user
profile, task summaries, proactive topics, contacts and digests, call history, call persona,
templates and rules, skills, settings and so on) is stored in plain files and goes to a new
phone with Android's system backup and device-to-device transfer (`allowBackup` in
`AndroidManifest.xml`; rules in `res/xml/data_extraction_rules.xml`, and
`res/xml/backup_rules.xml` on Android 11 and older). These stores used to be KeyStore
encrypted too; the first start after the update rewrites them as plain files and deletes
the old keys (`PlainData`).

System backup leaves out the secrets above (fill them in again on the new phone), raw
notification text (encrypted, kept at most two days), call recordings, the Linux sandbox,
offline voice packs, library attachments and WebView data; cloud backup also leaves out run
records (size limit), device transfer carries them. To carry the secrets too, use the
export below.

## What it does

`BackupEngine` walks the app's files directory and SharedPreferences, decrypts
every encrypted file with its own KeyStore key, and packs the plaintext into one
ZIP with a `manifest.json` (backup format version 1). Import validates the whole
ZIP first (manifest, version, entry list, paths), then re-encrypts every secret
under the fresh install's KeyStore keys.

## What is included

Everything in the app's files directory and SharedPreferences except the
directories listed below. That covers:

- Providers and model keys, chats, personas, skills, memory,
  task run records (without their screenshots), proactive data, schedules.
- Mini apps and their data (each mini app's database is written back to disk just
  before export).
- Linked channel accounts: WeChat, Telegram, Discord and Slack.
- Connection secrets: the token computers use to reach Mika's MCP server, the
  relay pairing, MCP server credentials, and network/container proxy settings.
- The device unlock credential (the PIN or password Mika uses to unlock the phone,
  if you set one) and project environment variables.
- Settings, including web search/fetch keys, voice/speech accounts, call history and
  settings, device directory settings, and the app language.

All of these are written to the ZIP in plaintext.

## What is not included

- Directories deliberately left out because they are large or only make sense on
  this phone (`BackupEngine.excludedDirs`; import also leaves the new install's copy
  of them alone):
  - `sandbox`: the sandbox workspace;
  - `library-attachments`: file library attachments;
  - `voice-models`: offline voice packs (download them again after restoring);
  - `call-recordings`: call recordings;
  - `runs/*/screens`: screenshots saved with each task run (the run record itself is
    included).
- Wireless-debugging pairing (kept outside the files directory; re-pair after import)
  and the accessibility service setting (turn it back on in Android Settings).
- Caches and WebView data (cookies, site storage): they live outside the files
  directory.

A provider key or an encrypted preference value that can no longer be decrypted is
left out (listed in the manifest as `skippedProviderKeys` / `skippedPrefs`) and the
export still completes; the screen says how many were skipped. Any other encrypted
file that cannot be decrypted fails the whole export.

## Limits

- **128 MB cap.** Export stops with an error once the data would exceed 128 MB, and
  import refuses a ZIP whose contents are larger than that (the whole backup is read
  into memory to validate it before anything is written).
- **Newer backups are refused.** A backup exported by a newer Mika than the one
  installed is not imported; the screen asks you to update Mika first. A backup with
  an unknown format version is refused too.
- **Replace all.** When the install already has chats or providers, import needs a
  Replace all confirmation; files that are not in the backup are removed (except the
  excluded directories above).
- **Overwrite matching files.** With no chats or providers, import still asks for
  confirmation when a file in the backup would overwrite a local file with different
  content (preferences compared by value, other files by plaintext). Only files in the
  backup are replaced; local-only files stay. A corrupt local preference file counts as
  different, so a backup can restore it after confirmation. The app writes some state
  of its own (time zone, update checks), so restoring on a used phone, or on a freshly
  installed one, usually asks this once.

The ZIP contains all secrets in plaintext. The screen warns the user to keep it
private, not share it, and delete it after importing. Nothing is uploaded anywhere.

## After an import

Providers, chats and memory are loaded once at startup and cached in memory, so
the restored data only takes effect after a restart. The import dialog offers to
close the app; the user reopens it, re-pairs wireless debugging, and turns the
accessibility service back on.

## Code

- `app/src/main/java/com/wangzan101/mika/backup/BackupEngine.kt`: the ZIP
  engine, the excluded directories, the encrypted-file registry, the size cap and
  the manifest. Pure JVM, no Android APIs, so unit tests run it with a fake `KeyCipher`.
- `app/src/main/java/com/wangzan101/mika/backup/BackupPrefs.kt`: the single
  registry of SharedPreferences values stored as base64 ciphertext (the whole value,
  or every value of a JSON object such as image/video service keys), and the XML
  transform that decrypts them on export and re-encrypts them on import.
- `app/src/main/java/com/wangzan101/mika/backup/ui/BackupScreen.kt`: the Settings
  screen (export via the system file picker; import asks for Replace all or
  Overwrite matching files when the engine requires it).
- `app/src/test/java/com/wangzan101/mika/backup/BackupEngineTest.kt`:
  round-trip with two different keys, corrupt ZIP, unknown future format
  version, and import over existing data.
