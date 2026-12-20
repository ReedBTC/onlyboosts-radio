# Changelog

## 1.0.0

The first release.

- **Radio.** The top 100 songs on OnlyBoosts from the past year, shuffled without repeats, with your favorites
  mixed in, and songs recommended for you from your favorites and boosts, each saying why ("Because you boosted
  …"). Songs on your Don't Recommend list are never recommended. It plays in the background and on the lock screen, works with Bluetooth controls and Android Auto, and
  skips a song whose host does not answer.
- **Search.** A search bar on Home, above the radio. It finds songs and albums that have been boosted on
  OnlyBoosts as you type, most boosted first; More Albums From Podcast Index looks further. A tap on a song plays it
  and the radio carries on after it; a tap on an album opens its songs; each song has Favorite and Boost.
- **Radio Settings.** From the menu on the Home tab: start from the past year, past month or all time, or your
  favorites only, and play favorites as often as other songs, twice as often or three times as often.
- **Now Playing.** The full player keeps the tabs under it; a tab closes the player and opens that tab. A thin line
  sits over the tabs, and under the player they sit on a strip of their own, so they don't read as more player buttons.
- **Song Info.** From the ⋮ menu on the player, or a tap on the song's name: the song, artist and album, its
  figures and release date, what the artist wrote about it, who a boost pays and in what shares, and links to the
  song's page on OnlyBoosts and the artist's website.
- **Favorites.** Tap a favorite song to play it now; after it, the radio (or Shuffle Favorites) carries on. The song
  playing is marked in the list. A song whose audio can't be found says so. A tap on a favorite album opens its
  songs underneath it, to play one; its ⋮ menu has Play Album, which plays the album in order before the radio
  carries on.
  A favorited playlist stays on your list but is never added to the radio; the radio plays the songs and albums
  you favorite.
- **Recently Played.** The song playing now, marked with moving bars, then the ten before it, each with Favorite
  and Boost. Tap an earlier song to go back to it: it plays again, then the songs that followed it, in the same
  order, then the shuffle goes on.
- **Why This Song.** A line under each song says why it is playing: one of your favorites, recommended for you, or
  its place on the chart.
- **Covers Ready Ahead.** The covers of the next four songs load while one plays, so a skip shows its cover at once.
- **Download Favorites.** Your favorite songs kept on the phone, to play with no connection.
- **Song Actions.** Favorite, Don't Recommend, Play Less Often and Boost, under every song.
- **Play Less Often Settings.** On the Account tab: how long it lasts (a week, a month or for good) and how much
  less a song comes up (half as often, a third or a quarter).
- **Account.** Your wallet's name and balance, and the Don't Recommend and Play Less Often lists with each song's
  cover and artist.
- **Favorites.** Your Podcasting 2.0 favorites list (kind 10333), read and edited with the same rules as the
  OnlyBoosts website, and played on its own from the Favorites tab. A single (a one-track release) counts as its
  song: hearting it saves the song, a single saved earlier as an album shows among your songs with its heart
  filled, and unhearting it takes off whichever of the two your list holds. Saving to Nostr is on from the start; Save
  Favorites To Nostr in Account turns it off.
- **Boosting.** Nostr Wallet Connect, with the website's payment rules: splits from the song's value block at boost
  time, each confirmed separately (including Lightning addresses on their owner's own domain that Alby hosts), Retry for a failed split, and another wallet for a declined invoice. A boost
  interrupted by the app closing comes back on the next launch, and nothing in it is paid twice. The boost's note
  on Nostr links to the song's page on OnlyBoosts, as the website's notes do, so most apps show the cover and the
  artist under it. A **Default Boost Message** in Account fills the message box on every boost, where you can
  change or delete it before sending.
- **Log In.** Through Amber; the app never holds your Nostr key.

Not in this release: playlists, a For You tab, casting, GIFs in boosts and @mentions.
