# OnlyBoosts Radio

The Android music player from [OnlyBoosts](https://onlyboosts.social), the index of Nostr boosts for
value-for-value podcasts and music. It plays value-for-value music, learns from what you favorite, and pays artists
directly when you boost. It is **OnlyBoosts Radio** in stores and **OB Radio** under the icon.

OnlyBoosts Radio is in **alpha testing**. It changes often, and each version is a release candidate (1.0.0-rcN).
Install it at your own discretion.

## Installation

The app is installed and kept up to date with [Obtainium](https://github.com/ImranR98/Obtainium), which installs
Android apps straight from their GitHub releases. Android 8.0 or later is required.

1. Install Obtainium from its [releases page](https://github.com/ImranR98/Obtainium/releases).
2. In Obtainium, tap **Add App**, paste `https://github.com/ReedBTC/onlyboosts-radio` as the App Source URL, and tap
   **Add**.
3. Tap **Install**. The first time, Android asks whether Obtainium may install apps; allow it.

Obtainium checks this repository for new releases and offers each one as an update. An update installs over the
version you have and keeps your stations, pins and settings.

## Features

- **Stations.** A station mixes any of these sources: the OnlyBoosts chart, your favorite songs and albums,
  recommendations drawn from your favorites, and any playlist, album or song. Each source has its own sliders for
  how much of it plays. A station plays without end, changes as the chart and your favorites change, and can leave
  out songs you don't want or keep to decentralized music alone (DeMu Only). Three stations come ready to play.
- **Home.** Pin stations, playlists and albums to Home and put them in any order.
- **Favorites.** The heart saves songs and albums to your Nostr favorites list, the same list other Podcasting 2.0
  music apps read, so your favorites follow you between apps.
- **Playlists and albums.** Browse the playlists OnlyBoosts lists, discover albums recommended from what you favorite
  and boost, and play any of them in order or shuffled.
- **Search.** Songs and albums boosted on OnlyBoosts, songs from Music Index, and albums from Podcast Index.
- **Boosting.** Boosts pay through Nostr Wallet Connect and follow the OnlyBoosts website's payment rules exactly:
  the splits come from the song's value block at the moment of the boost, each split is confirmed separately, and a
  split whose outcome is unknown is never paid again. The rules are tested against vectors generated from the
  website's own code (`tools/boost-vectors`).

The app plays music only, and it plays without logging in. Favorites and the backup need a Nostr login; a boost made
while logged out pays the artist but posts no note to Nostr.

## Accounts And Keys

Logging in with an external signer (Amber, NIP-55) is recommended; the app then never holds your Nostr key. You may
instead paste your private key (nsec), which the app keeps on the phone only, encrypted with the Android Keystore
and excluded from Android backups; logging out deletes it.

Your stations and pins are backed up to Nostr when you are logged in, encrypted to your own key (NIP-44) and
readable only by you. The Don't Recommend list is kept the same way. The wallet connection is encrypted with the
Android Keystore and never leaves the phone.

## Problems

If the app stops by itself, **Account → Share A Problem Report** gathers what the phone recorded about it. The app
sends nothing on its own; you choose whether and where to send the report.

## Building From Source

With JDK 21 and the Android SDK installed:

```
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Release builds are signed with a key kept outside the repository. The package name is `social.onlyboosts.app`.

## License

GNU General Public License, version 3 or later; see `LICENSE`. An app built from this code must be published with
its source under the same license.
