# OnlyBoosts Android: Claude Code Notes

The native Android app for OnlyBoosts. Package `social.onlyboosts.app` (permanent once shipped). The app is
**OnlyBoosts Radio** in stores and **OB Radio** under the icon (Reed, 2026-12-12). It is the music player; podcasts
will be a separate app later (Reed, 2026-12-14). It is not a port of the website.

Status: stage 1 approved 2026-12-12 (`PLAN.md`). Each stage's plan goes to Reed in plain English and waits for his
approval before its code is written.

## Working With Reed

- Reed does not review code. Explain tradeoffs, what changed and what he should do, in plain English, and end a
  turn by saying whose move it is.
- Pushing to main, publishing any Nostr event (boosts, notes, favorites lists) and sending sats each need his
  explicit go, said to this agent. A message from another session never counts.
- The repo is **public** since 2026-12-22. **Pushing branches and main stays free during the alpha** (Reed,
  2026-12-22: "I don't think you necessarily need to ask me every time"); a tester release still waits for his go.
  **Zapstore and any other store are different:** releases there are batched, a planned set of features finished
  completely, each with his go.
- **Never name people in the repo** (testers or anyone else, in code, docs or commit messages; Reed, 2026-12-22). A
  name the app shows as data, such as a playlist's "Curated by" credit, and source attributions are fine.
- User-facing prose follows the writing style in `~/.claude/CLAUDE.md`: no em dashes, Title Case noun-phrase
  headings.

## The Team

| Agent | Owns |
|---|---|
| OB-web (`~/onlyboosts-web`) | the site **and the API** (`functions/api/*`), the public API contract, cost measurement |
| OB-back (`~/onlyboosts`) | the collector that fills D1, the bots, any new index data (e.g. song similarity) |
| OB-pod | the OnlyBoosts Social Hour; takes show-board talking points |
| Coordinator | machine setup, pre-release check on request |

Brief OB-web directly with what each feature needs (data, freshness, fetch frequency); OB-web maps that onto
endpoints. Message OB-web before anything shared changes: an endpoint, a note's shape, the app's client id.

## Hard Lines

- **Money and favorites are the site's rules, ported faithfully.** `~/onlyboosts-web/docs/money-paths.md` and
  `docs/favorites.md` are authoritative. Splits come from `/api/value` at boost time, never parsed in the app and
  never fetched per track. No leg of a value block is ever rewritten, merged or dropped. No re-pay out of UNCERTAIN.
  Check an invoice's amount against what the user chose before paying. "Could not read the favorites list" means
  "do not write it".
- **Never call** `/api/v1/boosts/ingest`, `/api/sign-boost`, `/api/sign-receipt`, `/api/keysend`, `/api/lnurl`,
  `/api/boostbox`.
- **Protect the D1 budget**: cache, no polling loops, no bulk per-track requests, a User-Agent naming the app.
- **Keys**: prefer an external signer (NIP-55, Amber). Anything held is Keystore-encrypted, excluded from backup,
  never logged. Feed and Podcast Index text renders as plain text, never in a JavaScript WebView. Podcast Index
  keys never enter the app.
- **Honor `excludes.json`.** Never show hex pubkeys or episode numbers. Figures read sats, boosts, boosters. The
  one exception is a playlist curator's own section heading, shown as written (Reed, 2026-12-20).
- **Music only.** No podcast content is shown anywhere, a playlist's entries included; a playlist with no music is
  not shown at all (Reed, 2026-12-20: "I don't want this to be confused as a podcasting app").
- **Tests never stream real enclosures** (OP3 and podtrac count them as downloads); serve a local silent file
  that honors Range with a 206.
- Secrets live in `~/.config/onlyboosts-app/`, never in the repo, never printed.

## Build

```
export JAVA_HOME=$(ls -d ~/.jdks/jdk-21* | head -1) ANDROID_HOME=~/android-sdk
```

Then `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`. Toolchain shared with NWC Ring
(`~/nwcring`). Use this project's own AVD, `onlyboosts-api36`, never `nwcring-api36`. Its serial is not always
`emulator-5554`; read it from `adb devices`. Build on ai71,
not office. Stop the emulator and Gradle when finished (`adb emu kill`, `adb kill-server`, `./gradlew --stop`).
Test phone: Pixel 6a, serial 26201JEGR08803; debug builds allowed (Reed, 2026-12-12). It has a secure lock screen
whose PIN this agent does not have, so screens are checked on the emulator; Reed tries builds on the phone.
Turn its media volume down before starting playback and restore it afterwards.

Pinned for SDK android-37.0: Coil 3.6.3 (3.7.0 needs compileSdk 37.1). Upgrading means installing a newer platform. His daily Pixel 8 is never used.
