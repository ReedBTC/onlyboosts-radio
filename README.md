# OnlyBoosts Radio

The Android app for [OnlyBoosts](https://onlyboosts.social), the index of Nostr boosts for value-for-value podcasts
and music. It is **OnlyBoosts Radio** in stores and **OB Radio** under the icon.

## Radio

A music station that plays continuously: the top 100 songs on OnlyBoosts from the past year, shuffled, with your
favorites mixed in. There is no queue to manage; you press play and let it run. Under every song are four actions:
Favorite, Don't Recommend, Play Less Often and Boost.

The Home tab holds the radio and its settings: the chart it starts from (past year, past month or all time, or your
favorites only) and how often favorites play (as often as any other song, twice as often, or three times as often).
The settings are kept on the phone. The player lists the last ten songs played, each with Favorite and Boost.

## Downloads

Download Favorites, on the Favorites tab, keeps every favorite song on the phone so the radio and Shuffle Favorites
play with no connection. It uses Wi-Fi unless Use Mobile Data is on, and songs download while the app is open or
the radio is playing. A song leaves the phone only after a trusted read of your favorites list no longer holds it;
a list that could not be read never deletes anything.

## Boosting

Boosts pay through Nostr Wallet Connect and follow the OnlyBoosts website's payment rules exactly: the splits come
from the song's value block at the moment of the boost, each split is confirmed separately, and a split whose
outcome is unknown is never paid again. The rules are tested against vectors generated from the website's own code
(`tools/boost-vectors`).

## Keys And Privacy

Logging in is through an external signer (Amber, NIP-55); the app never holds a Nostr key. The wallet connection
is encrypted with the Android Keystore and excluded from backups. Don't Recommend is a NIP-44 encrypted list
readable only by its owner; Play Less Often stays on the phone.

## Building

```
export JAVA_HOME=$(ls -d ~/.jdks/jdk-21* | head -1) ANDROID_HOME=~/android-sdk
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Release builds are signed with a key kept outside the repository and read from
`~/.config/onlyboosts-app/signing.properties`.

## Package

`social.onlyboosts.app`

## License

GNU General Public License, version 3 or later; see `LICENSE`. An app built from this code must be published with
its source under the same license.
