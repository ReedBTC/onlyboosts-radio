# OnlyBoosts for Android: Plan

This document records the decisions Reed has made about the app and the plan for each stage of the build. A stage's code is written only after Reed approves its plan.

## Decisions

| # | Decision | Date |
|---|---|---|
| 1 | The app is **OnlyBoosts Radio** in stores (Zapstore and later Play) and **OB Radio** under the icon. Other features can join it without a rename, the way the .fm apps outgrew radio; podcasts will not (decision 12). | 2026-12-12 |
| 1a | The radio plays songs only: a live stream is left out, and anything over **20 minutes** is skipped once and never picked again, with the next song on the chart taking its place. Live-event recordings may get their own category later. | 2026-12-12 |
| 1b | Three separate actions while a song plays: **Favorite**, **Don't Recommend**, **Boost**. Never "thumbs up" or "thumbs down", and boosting never favorites a song (or the reverse). | 2026-12-12 |
| 1c | **For You**: from the first favorite, the radio mixes in music recommended from the listener's favorites (the site's `/api/v1/recommend`), leaning on it more than the chart as the list grows. The exact mix is to be proposed. | 2026-12-12 |
| 1d | **Don't Recommend on a favorite** asks whether to remove it from Favorites as well. **Play Less Often expires** (removed from the app 2026-12-24, see 7; a week, a month or forever were Reed's options): no question at tap. Since 2026-12-14 the listener sets how long (a week, a month by default, or for good) and how much less (half as often by default, a third or a quarter) on the Account tab; a song already on the list keeps its own date. | 2026-12-12 |
| 2 | Package name `social.onlyboosts.app`. It is permanent once the app ships. | 2026-12-12 |
| 3 | The repository `ReedBTC/onlyboosts-radio` (named onlyboosts-app until 2026-12-22) was private until Reed made it public on 2026-12-22; testers install from its GitHub Releases through Obtainium. People are not named in the repository. | 2026-12-22 |
| 4 | Debug builds may go on the Pixel 6a test phone. This agent never connects to Reed's daily phone; Reed installs release builds on it himself (from 2026-12-13). | 2026-12-12 |
| 5 | The opening screen leads with a large Play Radio banner. The bottom tabs are Radio, Favorites, Playlists (Coming Soon) and Account; For You comes later. | 2026-12-12 |
| 6 | **Don't Recommend** (never "ban", "block" or "mute") keeps an item out of recommendations and the radio's picks only. It applies to songs, albums, artists and shows, never people. It is always private. | 2026-12-12 |
| 7 | **Removed 2026-12-24** (Reed: "I don't think we're offering that at all as a thing anymore"; its button left the player 2026-12-21, and its list and settings later). **Play Less Often** is a separate, softer private list: the song stays in the radio but comes up less. | 2026-12-12 |
| 8 | What the radio plays: see The Radio's Song Pool below. | 2026-12-12 |
| 9 | Every standard Android media behavior works, as in any first-class music player; that is why this is a native app and not a web app. | 2026-12-12 |
| 10 | Polish wanted: swipe down to close Now Playing, a dark Now Playing tinted to the album art, and casting to Chromecast and speakers. No sleep timer. | 2026-12-12 |
| 11 | The first Zapstore release waits for a fuller app, one Reed is comfortable leaving without updates for several weeks; until then he uses test drops on his own phone. | 2026-12-14 |
| 12 | **Podcasts will be a separate app**, not a part of OB Radio: listeners keep music and podcasts in different apps and switch between them often. OB Radio stays the music player. Its icon shows a play button, never music notes: Reed picked the OnlyBoosts bubble with a play button in it, so the site has waves in the bubble and a podcast app would have headphones. | 2026-12-14 |
| 13 | **Layout, from Reed using the app** (2026-12-14): Recently Played puts the song playing on top, marked with moving bars, so the list shows which way it runs. Home's radio card is half its old height with an OnlyBoosts graphic in place of a wall of covers, and Radio Settings sits behind a menu (⋮) on Home. The Account tab is a plain settings list with no pill buttons; the wallet shows its name and balance; the lists show cover, song and artist with Remove beside each. | 2026-12-14 |
| 14 | **The first release is a Nostr release**, to a few invited testers through a private page that Obtainium follows; no lock or login gate ("good enough privacy for what it is"). Zapstore comes after; **Google Play comes later, for the main launch.** | 2026-12-19 |
| 15 | **License: GNU GPL 3** (GPL-3.0-or-later), not MIT: anyone who ships an app built from this code must publish their source under the same license. Reed: "whoever picks this up and uses it should also have to... open source it... so we can all learn from what they're using and what they're doing." The app's libraries (Kotlin, AndroidX, Media3, OkHttp, Coil) are Apache 2.0, which GPL 3 accepts. NWC Keys keeps its own license. | 2026-12-20 |

## The Radio's Song Pool

The radio shuffles one pool of songs, made of two parts:

1. **The top 100 songs of the past 365 days**, ranked by OnlyBoosts chart rank.
2. **All of the listener's favorite songs.**

The pool never shrinks when the listener marks a song Don't Recommend. The song leaves the pool, and the next song on the chart takes its place, so the 100 becomes the top 101 with one removed, then the top 102 with two removed, and so on. In Reed's words, the listener is "not narrowing down their list of songs; they're just getting more specific." Don't Recommend on an album or an artist removes all of its songs the same way, and each is replaced from further down the chart.

The details below were approved by Reed on 2026-12-12:

- **A favorite that is also on the chart** counts as a favorite, and the chart part skips it and takes the next song. The 100 chart songs are therefore always 100 songs beyond the listener's favorites.
- **Shuffle without repeats.** Every song in the pool plays once before any song plays twice, and the order is reshuffled each time through. A Play Less Often song plays on one pass in two (the default), three or four, as the listener sets it. Each radio session starts at a random point in that cycle: a session usually ends inside its first pass, and starting every session at the first pass would play those songs at the full rate.
- **A favorite album or show** contributes its songs only once Favorites exist in the app (stage 2). Until then, the pool is the chart alone.
- **A song that fails to play** (a dead link on the artist's host) is skipped silently and retried the next day.
- The chart is fetched at most a few times a day and kept on the phone, because the chart changes slowly and the OnlyBoosts server has a monthly read budget.

## Stages

1. **The radio plays.** No login. The top 100 songs of the past year, shuffled, playing continuously. (Plan below.)
2. **Log in and Favorites.** Log in with an external signer (Amber), view, edit and shuffle favorites, and the heart works. Favorites join the pool.
3. **A personal radio.** Don't Recommend and Play Less Often, saved privately on Nostr and shared with the website.
4. **Boosting.** It follows the website's payment rules exactly. It requires Reed's go before any sats move, and a decision on how the app's boosts are labeled in the OnlyBoosts index.
5. **Before Zapstore.** Recently Played, downloaded favorites, a Home tab, and radio settings. Approved by Reed 2026-12-13 ("You can start working on anything you're ready for"). (Plan at the end.)

## Stage 1: The Radio Plays

### What It Does

- The app opens on the Radio tab, with a large **Play Radio** banner. One press starts the radio, and it keeps playing until stopped.
- While music plays, a **now-playing bar** sits above the tabs on every screen, showing the artwork, the song, the artist, and play/pause and skip buttons.
- Tapping the bar opens **Now Playing**: large artwork, the song, the artist and album, the song's OnlyBoosts figures (sats, boosts, boosters, in that order), and play/pause and skip. The heart, Boost and Don't Recommend buttons arrive in later stages.
- The radio keeps playing with the screen locked or another app open. It shows controls on the lock screen and in the notification shade, answers headphone and car buttons, pauses for a phone call, and pauses when headphones are unplugged.
- The **Favorites** tab says that logging in to see favorites is coming. **Playlists** says Coming Soon. **Account** says that logging in is coming.
- Songs hidden by OnlyBoosts' exclusion list are never played, the same as on the website.

### Native Media Features

Reed's requirement (2026-12-12): the app works like any first-class Android music player; that is the reason it is a native app and not a web app. The radio is a media library service, which provides:

- Lock-screen and notification controls with artwork and a seek bar, and Wear OS controls.
- Playing with the app closed or swiped away.
- Bluetooth, headphone and car buttons, including a play press that starts the radio when the app isn't running.
- Android's "resume" card after a reboot, picking up the last song where it stopped.
- Pausing for calls, lowering the volume for navigation prompts, pausing when headphones are unplugged.
- Android Auto, as a media app with one station. A sideloaded app appears in Android Auto only after enabling unknown sources in Android Auto's developer settings.
- "Play OnlyBoosts" from Google Assistant.
- In the app: previous, skip, a seek bar with elapsed and remaining time.

### What It Does Not Do Yet

No login, favorites, boosts, Don't Recommend or Play Less Often. No Play Store listing.

### How It Is Built

- **Kotlin with Jetpack Compose**, Google's current toolkit for Android screens.
- **Media3 (ExoPlayer)**, Google's own audio player library, which provides background playback, lock-screen and notification controls, Bluetooth, and call interruptions in the standard way.
- It runs on Android 8 and newer, which covers nearly every phone in use.
- The app identifies itself to the OnlyBoosts server by name in every request, so its traffic is visible separately from the website's. It calls none of the website's payment or signing endpoints.
- What the app needs from the server goes to OB-web, which owns the API, before the code is written.

### Testing

- Automated tests play a silent audio file served from the test itself, never a real song, because podcast analytics services count every real stream as a download.
- The real test is Reed listening on the Pixel 6a: an afternoon of background play with the screen locked, a Bluetooth speaker or headphones, and a phone call in the middle.

### Done When

Reed has listened on the Pixel 6a and the radio played continuously, kept playing in the background and on the lock screen, and recovered from a call, a dead song and a lost connection.

## Stage 2: Log In And Favorites

### What It Does

- **Log in with Amber**, the Android signer app. The app never holds the Nostr key; Amber signs, encrypts and decrypts on the app's behalf, and asks the member's permission the way it does for any app. The Account tab shows the member's name and picture.
- **The Favorites tab** shows the member's favorites list (the same kind 10333 list the website, Boost Me Bitch and StableKraft share), grouped as Songs, Albums and Artists, with artwork and names. Podcasts and episodes on the list are kept and counted but not shown, since the app is music only for now.
- **Shuffle Favorites** plays the favorite songs, plus every song of each favorite album, in one shuffle.
- **Favorites join the radio**, as decided in The Radio's Song Pool.
- **The heart** on Now Playing favorites or unfavorites the song playing. A favorite can also be removed from the Favorites tab.

### Keeping The List Safe

Losing a member's favorites list is the worst thing the website or the app can do; other apps have published short lists over Reed's twice. The app follows the website's rules exactly (`~/onlyboosts-web/docs/favorites.md`, Protecting The List):

- **The merge** is a faithful port of the shared format's reference code, and it must pass the format's own conformance test cases unchanged, exactly as the website's copy does.
- **A read is trusted** only when enough relays answer; an empty answer waits for every relay. An untrusted read publishes nothing.
- **The phone's copy is a floor.** The newest list the phone has read or published is kept and read beside the relays, so a relay holding an old list cannot take the phone backwards.
- **Nothing is published over a list that shrank or cannot be checked.** Where the website shows a card offering to put the list back, the app says plainly that the list changed elsewhere and points to the website to review it.
- **Before signing**, every entry the read held must still be there unless the member removed it, and every change must have happened.
- **A private list** is opened with Amber's NIP-44 encryption, never the older NIP-04.
- **Publishing** goes to the same relays the website publishes to, so no app reads a stale copy.

The first real publish from the app waits for Reed's go. The design is reviewed by OB-web before any write code is used on a real list.

### Stage 2 In Two Steps

1. **Read only**: log in, the Favorites tab, Shuffle Favorites, favorites in the radio. Nothing is published.
2. **Writing**: the heart and removing favorites, built to `docs/favorites-writer.md` (OB-web's review). Tested on a
   throwaway npub first. **The Coordinator reviews all of it before Reed uses it with his own key** (Reed,
   2026-12-12). It includes the minimum way out of a refusal, Keep N and Not now.

### Later: Recovering A List

Reed (2026-12-12): the website's tools for recovering a favorites list that went wrong elsewhere come to the app
too, as their own phase, so the app can never be the thing that leaves a member stuck: the shrink card's entry-by-
entry comparison, Put back, and the download of an earlier version.

### For You: Notes From OB-web (2026-12-12)

**Since 2026-12-20 (songs first, Reed): For You reads the endpoint's `songs` list instead** (up to 100 songs, each
with a `because`). Favorites go as `{feed, item}` pairs for songs and bare feed guids for albums favorited whole;
`exclude` carries Don't Recommend; no resolve call and no feed reads. The notes below describe the album version
it replaced.

- `POST /api/v1/recommend` with `limit: 50`; use the `music` list only. Seeds: every music favorite's album guid
  (a favorited song seeds its album). Call on login, at most once per 10 minutes after a favorite changes, otherwise
  daily; cache 24 h; never per track. Roughly 5 to 10 thousand D1 rows per call.
- Feed URLs for recommended albums: one `POST /api/v1/favorites/resolve` per refresh (`feeds`, cap 500).
- One seed returns at most 20 albums, and an album with fewer than three boosters returns none, so the chart fills in
  when `music` is empty.
- Sending `pubkey` also seeds with every show the member boosted (Reed's call, pending).
- The decrypted private half may be sent, as the site does; never log the body.
- Don't Recommend filters the rows on the phone until its design review decides otherwise.

### The Personal Radio Pool (Reed, 2026-12-12)

Every listener has one hidden pool the radio shuffles from; it is never shown as a list. It only grows by addition:
the top 100 chart, plus their favorites, plus songs they boosted, plus For You recommendations (boosts count as
taste, as on the site). A brand-new listener gets the top 100. **At least 100 songs, at most about 500**, so songs
come back around. Favorites are never trimmed and play more often than the rest (proposed: twice as often); when the
pool is over the cap, the chart's tail goes first, then the weakest recommendations. Later: start from a chosen
playlist (e.g. one made on Boost Me Bitch) instead of the chart, still filled up to 100.

## Stage 5: Before Zapstore

Reed's requests of 2026-12-13, from his first day with the release build on his own phone. Approved the same day.

### Recently Played

Reed, 2026-12-13: the last 10 songs, on the player screen, each with Boost and Favorite only. A History button at
the top right of Now Playing opens a Recently Played sheet: the ten songs before the one playing now, newest first,
a replay moved up rather than repeated. A song is recorded once it actually plays, so a dead link or a skipped
non-song never appears. Kept on the phone only, across restarts. Built and on main.

### Downloaded Favorites

- One switch on the Favorites tab, Download Favorites. While it is on, every favorite is kept on the phone, a new
  favorite downloads when it is hearted, and a song that is unhearted is removed.
- Wi-Fi only by default, with a setting to allow mobile data.
- A small downloaded mark beside each song that is on the phone, in Favorites and on Now Playing.
- The space used is shown, with a button to remove all downloads.
- A downloaded song plays from the phone everywhere, radio included. With no connection, the radio keeps playing
  from the downloaded songs alone.
- The files come from each artist's own host, as streaming does, so the OnlyBoosts server is not involved. Each
  download counts once in the artist's download stats, as a podcast app's would; later plays from the phone do not.
- Built on Media3's download manager. Tests download only the local silent file, never a real song.
- Built 2026-12-13. As built: turning the switch off asks first, then removes every download (no separate button).
  There is no download service, so songs download while the app is open or the radio is playing and resume the next
  time either starts. A download is removed only on a trusted read with its private half open that no longer holds
  the song or its album; a failed feed fetch or an untrusted read never deletes anything. Each download's cover art
  is cached too. Logging out removes the downloads.

### The Home Tab

- The Radio tab becomes Home, and the radio is the first thing on it.
- The radio card is redesigned: a mosaic of album covers from the listener's own radio, a line saying what it plays,
  a large play button, and the song playing now while it plays.
- Screenshots go to Reed for approval before the design is final.
- Built 2026-12-13, awaiting Reed's look. The card shows six covers: the chosen chart period's top songs, or the
  listener's favorites for Favorites Only. They come from the chart copy the radio already keeps (fetched at most
  every six hours), so Home adds no requests of its own beyond the first fetch of a newly chosen period.

### Radio Settings

- On the Home tab, under the radio card.
- How often favorites play: as often as other songs, twice as often (today's behavior), or three times as often.
- What the radio starts from: the top 100 of the past year (today's behavior), another chart period where the API
  offers one, or favorites only. A chosen playlist joins this list once Playlists exist.
- Kept on the phone only at first. Following the account to the website would go through `onlyboosts:settings`,
  under OB-web's read-merge-write rules.
- Built 2026-12-13. Periods offered: past year, past month, all time (the API also has a past week, but it holds only
  about 50 songs, too few for a radio). A change replaces the songs queued after the one playing, so it is heard
  from the next song. With three times, a favorite plays once in each third of a pass. Favorites Only with no
  favorites (logged out, or none yet) plays the past year's chart. The rank line on Now Playing names the period
  the song's rank is for.

## Later: Radio Stations (Reed, 2026-12-16)

Not to be built yet; recorded so the pieces built before it point the same way.

- **Home becomes a page of radio stations.** Today's radio is the default station and always stays at the top.
  Under it, a blank card the same size invites the listener to create a new one (the wording is still open).
- **Creating a station** opens a screen for its sources and settings. One station might play only favorites;
  another might leave favorites out entirely. Today's Radio Settings sheet is the seed of that screen.
- **Sources are the larger open item.** Today the only source is the top 100 over a chosen period, plus favorites.
  Reed wants many more:
  - playlists, built on the website first;
  - artists;
  - what OnlyBoosts recommends for the listener (albums, songs);
  - others to come.
- Each new source needs data from the site, so each goes to OB-web as a need (what, how fresh, how often it is
  fetched) before it is built, under the D1 budget rules.

Added 2026-12-18 (Reed):

- **OnlyBoosts' data is the app's differentiator.** The site connects listeners, songs and artists through boosts;
  that is what a recommendation engine is built from, and other value-for-value music apps do not have it. Stations
  are where the app should put it to work.
- **A single song can be added to a station** without favoriting it. Example: a Christmas station built from a
  Christmas playlist plus a few chosen Christmas songs that do not belong in favorites. Search is one way to find
  the song; "add to a playlist" will sit beside it once playlists exist.
- **Favorites and Playlists will probably merge** into one tab eventually, since a listener does most of the same
  things with either.
- Playlists come to the website first; the app takes them up after.

## Search, Favorites and the Queue (Reed, 2026-12-18)

- **Search is music only and lives in the app only.** The website's own search stays exactly as it is; OB-web added
  opt-in `medium=music` forms of `/api/v1/search` for the app (songs, D1 albums, Podcast Index albums), and existing
  calls answer byte-for-byte as before. Built on main; it ships once OB-web's change is on production (Reed's go in
  OB-web's tab, then the Coordinator's check).
- **Favorites play.** A tap on a favorite song plays it now, then the radio or Shuffle Favorites carries on. A
  favorite album opens like a drawer to its songs; its ⋮ menu has Play Album.
- **The queue.** Reed's idea: the radio queues songs and the listener can cut into that queue (an album, a song from
  search), with the app keeping track. What exists is "play this now, then the radio resumes". A visible Up Next
  list, with Play Next and Add to Queue, is the step beyond; not built.
- **Albums versus songs is open**, for Reed, OB-web, OB-back and OB-app to settle together. About four in five
  boosted music feeds hold a single boosted song (OB-back and OB-web, 2026-12-18), and Reed doesn't want albums
  overemphasized. Search's folding of singles out of its Albums list is provisional until that is decided, and the
  site and app should follow one rule.
- **Release pace** (Reed accepted): small fixes he asks for ship right away; features ship together.

## Playlists (Approved By Reed, 2026-12-20)

Reed's brief, 2026-12-20: the Playlists tab holds the member's favorited playlists, with a way to browse the rest and
save them; a playlist can be pinned to Home; and "when you click play on a playlist, the player shouldn't go on
forever like a station. It should just play the playlist. And it should offer to let you play it straight through or
shuffle it." No playlist creation. The station creator and a stations tab are a separate, later project.

Reed approved the plan the same day with the rulings recorded in each section ("other than those little things
there, I approve. Why don't you start building with that feedback?").

### The Playlists Tab

- **Browse Playlists** sits at the top and opens every playlist OnlyBoosts lists (42 today), in the website's
  all-time chart order: cover, name, size and maker ("141 songs · Curated by ChadF"), with a box that filters by name.
- **Favorite Playlists** underneath (first built as "Your Playlists"; renamed by Reed on 2026-12-20): the playlists
  on the member's favorites list, the same list the website writes, so a playlist hearted on the website appears
  here and the reverse.
- The tab always opens on this front page. Logged out, the Favorite Playlists section says that logging in keeps
  favorited playlists there and offers Log In; with none favorited, it says how one gets there. (The first build
  opened straight on the browse list in those two cases, and Reed, logged out, could not find his way back to his
  favorites.) Browsing, playing and pinning need no login; the heart does.
- A favorited playlist that OnlyBoosts does not list is shown under its name as not playable here; the heart can
  still remove it. The entry itself is never touched (OB-web).

### A Playlist's Screen

- Cover, name, maker and size, then one row of four: **Play**, **Shuffle**, the heart where the playlist can be
  favorited, and Pin To Home (Reed, 2026-12-20: "play, shuffle, heart, like favorite, and pin to home"; the heart
  and the pin were first in the top bar and a ⋮ menu).
- The songs in the curator's order.
- The curator's own section headings sit between the songs ("166th Edition", "26 plays" on ChadF's lists), as plain
  text (Reed: "I think we try to respect the curator's section labels"). They are the curator's words, not a number
  OnlyBoosts computed, so the rule against episode numbers does not reach them. Reed confirmed it on 2026-12-20 for
  a heading that carries the curator's own episode number ("... | Ep. 004"): "If they write an episode number in
  there, that's fine."
- A tap on a song plays the playlist from that song onward.
- A song with no audio address (about 7% of the largest playlist; the collector has not resolved its feed) is shown
  dimmed and is skipped. The app never reads album feeds to find it.

### Playing A Playlist

- **Play** runs the songs in order from the top. **Shuffle** plays each song once in a random order. Either way the
  player stops after the last song; pressing play again starts the playlist over. Only stations loop, unless the
  listener turns Repeat on from the player (The Queue Panel, Shuffle And Repeat, below).
- Now Playing names the playlist where the radio gives its reason for a song. Skip, previous, seek, the lock screen
  and Bluetooth behave as they do for the radio, and the four buttons act on the song.
- A dead link is skipped, as on the radio. Anything over 20 minutes is skipped too (decision 1a; two of the first 500
  songs in the largest list).
- **Don't Recommend inside a playlist (Reed):** by default a playlist plays everything in it, whether or not the
  listener said Don't Recommend. A setting on the Account tab, off by default, leaves Don't Recommend songs and
  albums out of playlists too (the same match the radio makes: a song, or the album it is on; an artist is not
  matched by either). Pressing Don't Recommend while a playlist plays still skips the song playing.
  Play Less Often has no effect in a playlist.
- **Music only (Reed, 2026-12-20, after trying the first build: "we just don't surface podcasts in any way").** A
  playlist entry that the index marks as something other than music (a podcast episode a curator put in a list) is
  not shown at all: not listed, not counted, not played. A section heading left with no songs under it goes with
  them. A playlist that holds no music is not shown either, in Browse, in the member's playlists or among the pins.
  The phone learns that by reading a playlist once; the directory's own count of each playlist's music, asked of
  OB-web the same day, hides it from the start. This replaces the earlier wording (dimmed and not played).
- A favorite or a searched song tapped while a playlist plays is heard now, and then the playlist carries on.
  Starting the radio replaces the playlist, and the reverse.
- After a restart, Android's resume card and a Bluetooth play press return to the playlist where it stopped.

### Pinning To Home

- The radio card stays first on Home, under the heading **Pinned Stations** (Reed, 2026-12-20: "that's going to be
  the group where all the stations go"). Under it, **Pinned Playlists** lists pinned playlists: cover, name, size,
  and a Shuffle and a Play button. A tap opens the playlist; the buttons play it.
- Every playlist row has a ⋮ menu (Pin To Home or Unpin). A long press opens the same menu; it is a shortcut, never
  the only way.
- **No Discover Playlists row (Reed):** "I don't want to waste home screen space just showing them where the tab
  is." With nothing pinned, Home shows one hint, that playlists can be pinned here, with a link to the Playlists tab.
  The hint goes once something is pinned.
- **Every playlist can be pinned**, favorited or not (Reed).
- Pins were kept on the phone only in this round (Reed: "We'll do that when we build stations"). **Since
  2026-12-21 they are backed up with the stations and a logout clears them** (Where Stations Are Kept, under
  Stations).
- **Albums on Home (Reed):** in this round, after playlists, and limited to favorited albums, since the app has no
  way to browse albums yet: Pin To Home sits in a favorite album's ⋮ menu on the Favorites tab. A single is never
  offered as an album. A pinned album opens on the playlist screen and plays the same way. Pinned albums sit under
  their own heading, **Pinned Albums**, shown only while one is pinned. Reed, 2026-12-20, on a section for albums:
  "let's wait till we do the album stuff. That's going to be a different project." Whether album pinning stays in
  this round or waits for that project is an open question put to him.

### The Heart On A Playlist

- The website's rule, ported exactly (`docs/favorites.md`, A Playlist Favorite): a feed-level entry in the list's
  `musicL` run, joining an existing run and never opening a second, the medium passed through byte for byte; offered
  only where Podcast Index holds the playlist.
- **21 of the 42 playlists cannot be favorited under that rule** (measured 2026-12-20): 14 of v4vmusic.com's 18, both
  of podtunes', 2 of Boost Me Bitch's 4, and 3 of ChadF's 18, ChadF's Greatest Hits (first on the all-time chart)
  among them. Other apps resolve a favorite only through Podcast Index, so the website follows the same gate. A
  playlist submitted to Podcast Index (anyone can submit a feed) gains its heart a day later with no change to the
  app.
- **Your Playlists holds favorites only (Reed):** "if it can't be favorited, it can't be favorited. That's fine. But
  it can be pinned." A playlist that cannot be favorited shows no heart and one line pointing to Pin To Home.
- This is a new kind of write for the app's favorites writer, so it follows the stage 2 path: OB-web's review, the
  website's own test cases copied into the app's tests (`test-favorites-sync.mjs`, the Boost Me Bitch-shaped list),
  a throwaway account first, and Reed's go before any publish.

### The Queue Panel, Shuffle And Repeat (Reed, 2026-12-20)

Reed, after the first phone build: "Sometimes I want to know, where am I in this playlist? ... You slide up from the
bottom and it shows you where you are in the playlist. Like it shows you where you were, where you are right now,
and then you slide up this whole bottom panel and the player gets collapsed to this tiny little thing at the top."
And: "Not for the radio, but for when you're playing a playlist. I want the shuffle and the repeat mode button on
the player." His reference was a screen recording of another music app's player.

- **The panel.** While a playlist or a pinned album plays, a handle sits at the foot of the player: what it is
  playing from, and the place in it ("12 of 40"). Sliding it up, or tapping it, covers the player with the whole
  playlist in the order it is playing: the songs that have gone by dimmed, the one playing marked. The player
  shrinks to a strip at the top (cover, name, play and pause). A tap on a song goes to that song; a tap on the
  strip, a pull down or Back returns to the player.
- The radio has no panel. It has no fixed order to show; it keeps Recently Played.
- **Shuffle on the player.** Turning it on keeps the song playing and shuffles everything else behind it, each song
  once. Turning it off returns to the curator's order, carrying on from the song playing. The song is never
  interrupted. A shuffled playlist is shuffled again on each lap and after a restart.
- **Repeat on the player** goes round Off, All, One. Off is how every playlist starts, so Play and Shuffle on a
  playlist's screen always mean the same thing: through once, then stop. All starts the playlist over at its end
  (and when Skip is pressed on its last song). One plays the song again until the listener skips. The line under
  Play and Shuffle on the playlist's screen says which applies while that playlist is the one playing.
- Repeat never starts another lap after one in which nothing could play, and a new lap leaves out songs found
  unplayable, so a playlist of dead links stops like any other.
- Shuffle and repeat are remembered with the playlist across a restart. Starting a playlist again from its screen
  or a pin starts with Repeat off.
- **Not in the first version:** dragging songs into a new order, removing a song from the queue, Save and Lyrics.
- **How it is built.** The play order is the player service's. It shares the order and the place in it with the
  screens directly (they are one process), since a long playlist is thousands of songs. Repeat One is the audio
  player's own; Repeat All and Shuffle are the app's, because the audio player only ever holds part of a long
  playlist. For the same reason no outside controller (a car, a headset) can set the audio player's shuffle or
  repeat: before this change such a press would have scrambled or looped that part. A car's own shuffle and repeat
  buttons therefore do nothing for now; wiring them to the app's shuffle and repeat is a later step.

### Other Changes From The First Phone Build (Reed, 2026-12-20)

- A heart on each playlist that can be favorited, in Browse and under Favorite Playlists, and Favorite beside Pin To
  Home on a long press. The heart is drawn logged out as well and says what is needed when pressed.
- A pin at the end of every row in those lists, since every playlist can be pinned (Reed, after the second build:
  "What if we also include a pin icon there"). The heart sits before it where the playlist has one; he accepts that
  the hearts are not on every row until Nostr playlists exist.
- **A heart and Boost on each song of a playlist's screen** (Reed, after the second build: "so you could favorite or
  boost songs right from a playlist"). They are the song's own heart and Boost, as in Search and Recently Played. A
  song that cannot be played here (dimmed) has neither. Boost from a row names the playlist in the note, as a boost
  on a song playing from the playlist does; this is the website's rule for a song row on its playlist page
  (`docs/money-paths.md`). The payment is the song's own.
- Favorites: an opened album's songs are listed with their covers, set in under the album.
- The player's ⋮ menu has **Share**, which hands the song's name and its page on OnlyBoosts to Android's share sheet.
- A listener who is not logged in is asked once, the first time the app opens, whether to log in ("Log In" leads to
  the Settings tab, "Not Now" closes it). It is never asked again and never stands between the listener and Play.
- For later, from the same notes: a "pin to this station" button on the player once stations exist.

### The Favorites As A List (Reed, 2026-12-20)

Reed, after rc18: "it should kind of treat your favorites list as kind of like a playlist... where you can shuffle it
and repeat it and stuff like that on the player, and it would give you that little drawer at the bottom."

- **Shuffle on the Favorites tab now plays the favorites as a list**, the way a playlist plays: each song once, with
  the player's shuffle and repeat buttons and the queue panel. The player's heading reads Favorites and the panel's
  handle reads "Playing From Your Favorites". Before, Shuffle Favorites was a second station that looked exactly
  like the radio (the heading said OnlyBoosts Radio), which is what Reed ran into.
- **It stops at its end unless Repeat is on**, as his playlist ruling has it. This is a change from rc18, where
  Shuffle Favorites never ended. The station that never ends is still there: the radio with Radio Settings on
  Favorites Only.
- **Home has a Favorites section**, under Pinned Stations and above the pins: one row, Your Favorites and the number
  of songs, with Shuffle and Play. A tap on the row opens the Favorites tab. It is always there (it is not a pin);
  with no favorites, or logged out, it says so and has no buttons. Reed may give the Favorites tab's place in the
  bottom bar to something else later (albums), with this row as the way in.
- Play (not shuffled) goes in the order the Favorites tab lists them: the favorite songs, then each favorite album's
  songs.
- **The favorites keep their own rules, not a playlist's.** Don't Recommend takes out a song that is there only
  through a favorite album and never one favorited by itself, whatever the playlists setting says. With no
  connection, the list goes on to the next song kept on the phone (Download Favorites) and passes over the rest; a
  playlist or an album waits for the connection. A boost on a favorite names no playlist. Play Less Often does not
  thin a list, so it no longer thins Shuffle Favorites; it still does on the radio (Reed, 2026-12-20: "play less
  often should only be a stations thing").
- **The player's buttons while a list plays (Reed, 2026-12-20).** "The dont recommend button and the play less
  often buttons should only be on the stations player, not the playlists or favorites (or eventually albums)
  player. The exception would be if they have the dont recommend toggle on for playlists in settings." So the radio
  shows all four; a playlist, an album and the favorites show Favorite and Boost; and with Skip Don't Recommend In
  Playlists on, a playlist and an album show Don't Recommend as well, where the button then does take the song out.
  The favorites never do: that setting does not reach them. Play Less Often is never on a list's player, setting or
  not (my reading of the exception: it names the Don't Recommend setting, and Play Less Often changes no list). The
  buttons keep the size they have in a row of four, and sit in the middle. Seen on the emulator for the radio, a
  playlist and the favorites with the setting off and on; an album's player was not tried.
- The list is read from the phone's copy of the favorites when it starts and again at each lap under Repeat, so a
  song favorited meanwhile joins at the next lap. A restart resumes on the song that was playing, found by the song
  and not by its number, since the numbers move when the favorites change.
- The bottom bar's Account tab is **Settings**, with a gear (Reed, 2026-12-20). The login is still its first row.

### A Failing Connection And The Problem Report (2026-12-20)

A tester, on rc18: "I was listening to mutton mead and music playlist and it crashed for some reason. Was going to skip a
song but not sure if it crashed before I hit the button or not." Nothing came with it, and the app kept no record.

- **Not reproduced, and so not explained.** On the emulator: 400 skips through that playlist (2,104 entries) with the
  phone's copy of it in place ended with the app running (memory 181 MB at 50 skips, 214 MB at 400); and with the
  phone's copy deleted, Play and eight quick skips while it loaded (about five seconds for the first song) did not
  stop it either. What these runs cannot show: they play one 25-second silent file in place of every song, so a
  fault in decoding a real file, or over an hour of real listening, is untested. The playlist's songs come from
  OnlyBoosts in pages of 500 (five requests, once, then the phone's copy), not from Podcast Index. Reading every
  playlist's songs when the app opens would cost a request for each page of each playlist on every open, for a
  cause not shown to be the loading.
- **Found on the way: a failing connection was treated as dead links.** When songs would not connect while Android
  still called the phone online (a network changing under the app, a Wi-Fi sign-in page, a VPN dropping), each was
  written off for a day and skipped, one every few seconds: 23 songs in a minute and a half on the emulator, the
  screen walking down the playlist in silence. The first fix guessed (three in a row on different hosts meant the
  connection), which left three truly dead links in a row costing two to three minutes of silence, every time they
  came round, and a whole album on one host written off when the connection was what failed. Reed, 2026-12-20:
  "that's a problem."
- **The rule now: ask.** One or two songs that will not connect are taken for dead links and skipped, as before. At
  the third in a row, with nothing playing in between, the app asks whether it can reach OnlyBoosts at all (one HEAD
  for `https://onlyboosts.social/robots.txt`).
  - It cannot: the connection. The songs written off on the way are given back, nothing more is written off, and
    the song at hand is tried again after 5, 10, 20, 40 and 60 seconds, as when Android says there is no connection.
    If OnlyBoosts is still out of reach after five tries, the list moves on one song, not written off.
  - It can: the song is tried once more at once. If it fails again and OnlyBoosts still answers, its link is dead and
    it is written off like the two before it. If it plays, the failures were a passing break and the two before it
    are given back.
  - Seen on the emulator: with every link dead and OnlyBoosts reachable the radio passed a song about every three
    seconds, seven or eight on each third; with OnlyBoosts out of reach too it wrote two songs off, gave both back
    at the third, held that song, and played it within one retry of the connection returning.
  - The request: a plain file that runs nothing on the site and reads no database (OB-web confirmed, 2026-12-20, and
    will keep it out of any future site-wide code). The app's User-Agent, no cookies; any answer at all counts. Asked
    only when songs have failed, never on a timer, and no answer is kept for later: at most twice for each song
    written off this way, once per retry while the connection is down, and once for each song that times out.
  - What it cannot tell: a network that reaches OnlyBoosts but blocks the hosts the music is on (a filtered office
    or school network) looks like dead links, and its songs are written off for the day, a few seconds apart. And
    while OnlyBoosts itself is down, dead links met three in a row cost the old two to three minutes.
  - What it still costs a good song: a break shorter than three songs, or one Android notices before the third,
    is never asked about, so up to two songs can be written off for a day by a connection that failed and came
    back. That was so before, and is the price of passing one or two dead links without a pause.
  - **A host that never answers** (a timeout, as against a refusal) used to be waited on without end: the song sat
    there in silence until the listener skipped it. Now, when the player's own four tries have timed out (about 35
    seconds), the same question is asked. If OnlyBoosts answers, the list goes on to the next song; the song is not
    written off, because a weak signal can look the same, and then the cost is one song passed over. If OnlyBoosts
    does not answer either, the song is waited on as before. Seen on the emulator against a local server that
    accepts and never replies: on to the next song after 35 to 37 seconds each, nothing written off; and with the
    check made to fail, the same song held and retried. The cost: an album whose host has gone silent takes 35
    seconds a song to pass, each time it is played.
  - The check gives up after six seconds whatever the network does (a name lookup on a broken connection can hang
    for longer than the request's own timeouts), and that counts as no connection.
  - The radio has the same rule.
- **Found on the way: a song taken out at the moment the playlist handed over its next hundred** was looked up by a
  place that had just moved, which could take out a later song or end the playlist early. Fixed.
- **Share A Problem Report** (Settings, under Help). The app now writes down the last error nothing caught as it goes
  down, and the report adds Android's own record of why the app last stopped: a crash, not responding, short of
  memory, closed by the listener. That record is kept by Android across updates (seen on the emulator), so a tester
  who updates can still send Android's one-line reason for a stop on the build before; the trace of an error exists
  only for a stop on a build that has this. Nothing is sent by the app: the row opens Android's share sheet with the
  text. A key, wallet link, invoice, Nostr id or address in an error's words is taken out before it is written.
  Release builds shorten code names; `scripts/drop.sh` keeps each release's mapping beside its APK to read a report.
- **Next on a list's last song, from a headset, a car or the lock screen** (Reed, 2026-12-20: "our app needs to
  respect that"). The audio player has no song after the last one, so it told every outside control that Next could
  not be pressed there and dropped the press. The session now shows a player that keeps Next on offer for as long
  as a list plays, and on the last song does what the app's own Skip does: the list ends, back at its top, or starts
  over under Repeat. Seen on the emulator, on a last song reached by the one before it ending: the system lists Next
  as available, and the headset's key ended the list with Repeat off and started it over with Repeat on. The radio's
  play, pause, Next, Previous and resume after the app is closed were tried again through it. A car itself was not
  tried.

### Boosting

- A boost from the player pays the song's own value block, as today. No Boost Playlist button and no zap to a
  playlist's maker in this round.
- **A boost on a song that was started from a playlist, or made from the song's row on the playlist's screen, names
  the playlist in its note (Reed: yes).** The website's
  shape: the song's feed and item tags as usual, then the playlist's guid last, with no `k`. The payment is
  unchanged and other apps still credit the song; the playlist's page can count the boost. Never on a song played
  inside an episode.

### Data And Cost

OB-web built what the app needs on branch `playlist-app` (ob-v498) and merged it to the website's main as fde33ba7
on Reed's go in OB-web's tab (2026-12-20). It is live on onlyboosts.social (OB-web's production notice, checked
from here the same day), so the app builds against production and needs no preview origin for playlists.

- **The directory:** `GET /api/v1/playlists?limit=100`, following `next_offset`. One call reads 126 rows. Fetched
  when the Playlists tab, Browse or Home's playlist rows are opened, and kept on the phone for 6 hours; never on a
  timer.
- **A playlist's songs:** `GET /api/v1/playlists/<guid>?limit=500`, then `&after=<next>`. Each song now carries `url`
  (the audio file), `duration` and `show.single`. The largest playlist (2,096 songs) is 5 calls and about 3,400 rows.
  The first page is read when a playlist's screen opens and the rest on Play, Shuffle or scrolling.
- **The exclusion list:** the server filters excluded songs and playlists out of every answer, but a copy kept on the
  phone would outlive a new exclusion. The app therefore reads the website's `excludes.json` (a static file, no
  database read; OB-web has no objection) with the directory, at most every 6 hours, by conditional GET, and filters
  every phone copy, pin and queue by it. It is the primary filter, not a backstop: the song count moves within about
  a day for an excluded show and never for a single excluded song (OB-web). The match is the website's: a song goes
  when its item guid is in `episodes`, or its feed guid or its index show guid is in `shows`; a playlist goes when
  its own guid is in `shows`. `boosts`, `boosters` and keys starting with `_` are ignored. A playlist that leaves
  the directory is no longer playable and its pin says so.
- **Kept on the phone and refetched only on change:** a playlist is refetched only when its `changed` stamp moves
  (epoch seconds, on each directory row and on the playlist record; live on production since 2026-12-20). The stamp
  moves when a song is added, removed or swapped, when a song's title, art, audio or length changes, when a show is
  excluded or restored, or when the playlist's title or art changes, and never on an unchanged refetch. Should
  `changed` ever be null for a row, the earlier rule applies to that row: refetch when its `updated` or its song
  count moves, and once a week regardless (`updated` is the curator's own feed date and is not reliable alone).

### Outside This Round

Creating or editing playlists; stations and the station creator; Boost Playlist and Zap The Curator; downloading a
playlist for offline play; playlists in Android Auto's list; pins that follow the account; Nostr playlists.

### Build Order

1. Browse and play: the tab, the playlist screen, Play and Shuffle, favorited playlists read from the list, the
   Don't Recommend setting.
2. Pinning and Home's Pinned section. Emulator screenshots go to Reed before a drop.
3. Favorited albums pinned to Home.
4. The heart on a playlist, by the path above.
5. The playlist's tag on a boost.

## Albums (Approved By Reed, 2026-12-20)

Reed's brief, 2026-12-20: copy the playlists work for albums. The Favorites tab leaves the bottom bar; Albums and
Stations join it, and Home organizes the listener's music into stations, playlists and albums. The Albums tab opens
on the member's favorited albums with Discover Albums above them. Discovery should be personal ("we're better than
just counting sats"), built from what the listener and others favorite and boost. He approved the plan the same day
("I like the plan... you can get going on, I guess, both phases").

### The Bottom Bar And Favorites

- The bar reads **Home, Stations, Playlists, Albums, Settings**. Favorites is no longer on it.
- **Favorites opens from Home**: the Favorites row (a tap on it) and Your Favorites in Home's ⋮ menu. The screen is
  unchanged: favorite songs and favorite albums, Shuffle, and each album opening to its songs, so Shuffle Favorites
  still plays the favorite albums' songs. (My recommendation, not a separate ruling.)
- **Stations** shows the radio, the one station there is, with its settings, and a line that more stations come
  later. The station creator is still its own later project. (My recommendation; Reed approved the plan as a whole
  and has not ruled on this point by itself.)

### The Albums Tab

- **Discover Albums** at the top (phase 2), then **Favorite Albums**: the albums on the member's favorites list, the
  same list the website writes. Cover, name, artist, a heart and a pin on each row. A single is never listed as an
  album; a favorited single is a favorite song.
- Logged out, the section says that logging in keeps favorite albums there and offers Log In; with none favorited,
  it says how one gets there.

### An Album's Screen

- Cover, name, artist and size, then one row of **Play**, **Shuffle**, the heart and **Pin To Home**, then the songs
  in the album's order, each with its own heart and Boost.
- It plays as a list, as a playlist does: through once and stop, unless Repeat is on; shuffle, repeat and the queue
  panel on the player; Favorite and Boost on the player (and Don't Recommend with the playlists setting on).
- The songs are read from the album's own feed on the phone and kept for a day, as favorite albums are today; this
  costs OnlyBoosts nothing. An album that is not a favorite is played and resumed from that copy.
- **Any album can be pinned**, favorited or not, as any playlist can. (My recommendation, not a separate ruling.)
  Discover's rows carry a heart but no pin, since an album's songs are read only when it is opened; it is pinned
  from its own screen.

### Home

- Under Pinned Playlists, **Pinned Albums**: cover, name, artist, Shuffle and Play. With nothing pinned, one hint
  that albums can be pinned here, with a link to the Albums tab; it goes once an album is pinned.

### The Heart On An Album

- A feed-level entry (`["i","podcast:guid:F"]`) in the list's music run, the website's rule. The app has never added
  one, so it follows the stage 2 path: OB-web's review, the website's test cases, a throwaway account, and Reed's go
  before any publish.
- **A heart on a single saves the song, never the album** (the website's rule, Reed 2026-12-19, confirmed 2026-12-20).

### Discover Albums (Phase 2)

- **Albums For You first**: the albums recommended from the listener's favorites and boosts, from the For You request
  the app already makes once a day (asking for 50 albums in place of 1 costs about 1% more, measured by OB-web).
- **Then the top albums of the past 365 days**, filling in after however many were recommended, even one, and loading
  50 more at a time as the listener scrolls, as far as they go (Reed: "load 50 more, load 50 more, load 50 more if
  they want"). An album already shown as recommended is not shown again. Logged out, or with nothing to recommend
  from, the list is the top albums alone.
- **No singles** (Reed: "the album discovery should not include singles"; no switch). The site leaves them out of
  the recommended list before it is cut (OB-web, on a branch first) and marks each row; the chart leaves them out
  already.
- **A search box** at the top for albums by name (Reed: "search is going to be key"), the music-only album search
  the app already uses on Home.
- No "Because You Favorited" rows of albums: Reed ruled on 2026-12-19 that Because rows are songs.
- The top albums are read only when Discover opens and as the listener scrolls, kept on the phone for 6 hours, with
  fixed request addresses so listeners share the website's cache.

### Build Order

1. The bar, Favorites from Home, the Stations tab, the Albums tab with Favorite Albums.
2. An album's screen for any album, Pinned Albums on Home, pinning any album.
3. The heart on an album, by the path above.
4. Discover Albums: the top albums and search first (no site change needed), Albums For You once OB-web's change is
   on production.

Each phase goes on the Pixel 6a before the testers.

### Built (2026-12-20, Branch `albums`)

- All four steps are built and checked on the emulator against OB-web's preview: the bar, Favorites from Home, the
  Stations and Albums tabs, an album's screen for an album that is not a favorite (read, pinned to Home, played: the
  player says Album and "2 of 20"), Discover with Albums For You, the chart read 50 at a time to its end (about 270
  albums), search, and Back from an album returning to the same place in the list.
- **The album heart passed OB-web's review** unchanged (2026-12-20), with two more tests it asked for (a remove from
  the private half, and from another medium's run). Not yet pressed with a real signer: the first one goes on the
  throwaway account on the 6a.
- **Albums For You depends on OB-web's change** (`album_singles: false`, and `feed` on each row), live on its preview
  and not yet on production. Until it is, the app shows no recommended albums (a row is kept only where the site
  says it is not a single) and Discover is the chart alone. A release can therefore go out before the site's change
  without showing a single.
- Found while building: a song from an album no longer says "One of your favorites" under it; the player names the
  album already.
- **Fixed the same day, before any drop:** the site's exclusion list now applies to an album's screen ("OnlyBoosts no
  longer lists this album"), its pin on Home and its play, by the website's match (the album's guid, or a song's);
  an album with no feed address is looked for in the phone's own copies before OnlyBoosts is asked, and OnlyBoosts
  only when the phone has no copy of the album at all, through `/api/v1/favorites/resolve` (OB-web's choice: no
  boosts read, and it finds an album the index never saw through Podcast Index); two messages that named the Favorites tab now say Your
  Favorites, from Home; Discover opened again starts at the top with the search box empty.
- **Don't Recommend in the chart fill (Reed, 2026-12-20: "I agree with your don't recommend idea. I think hide
  them"):** Discover leaves out albums and artists the member marked Don't Recommend from the top albums too, as from
  Albums For You. The artist match needs the chart's `publisher` (OB-web, on preview, then production on Reed's go);
  until then only the album match applies. An album the index names no artist for (70 of 269 on the year's chart)
  cannot be matched by artist.
- **Passed the Pixel 6a (Reed, 2026-12-20):** "everything's working good. I favorited some albums. They're showing up
  on the thing. I pinned an album." The album heart's write was read back from the relays: the newest list adds the
  album to the music run, keeps the podcast and playlist runs, and loses nothing. An album taken off the list has not
  yet been seen on a relay.
- **Podcast Index in Discover's search (Reed, 2026-12-20):** when OnlyBoosts has no album for a search, Discover says
  so and offers Search Podcast Index; with results, More Albums From Podcast Index under them. One request, on the
  listener's tap. Podcast Index's rows say nothing of how many songs a feed has, so a single can appear there.
- **Favorites set apart on Home (Reed, 2026-12-20):** a ring and a faint tint in the brand's color around the
  Favorites row, so it reads as its own kind of thing beside the pinned playlists and albums.
- **Albums From Your Favorite Songs (Reed, 2026-12-20):** the site's recommendations never return an album the member
  has a favorite song from, since that album is one of their starting points. Reed: "what better way to figure out if
  you like an album to say, well, I already like one song on this album... it's one less step away." Discover
  therefore opens with its own section: every album the member has one favorite song or more from and has not
  favorited whole, the most favorite songs first, each row saying how many. Singles are left out, by the album's own
  feed (one song), which the favorites load already reads; an album whose feed could not be read is left out too.
  Albums For You and the top albums are unchanged beneath it. No request is added. The site may add a rail like it
  (passed to OB-web as Reed's idea).
- **Round after rc21 (Reed, 2026-12-20):** the system's Back on Stations, Playlists, Albums or Settings goes to Home
  instead of closing the app ("I wanted to go to the home screen"); a tab's deeper pages still go back within it.
  Home's Favorites is two rows: Your Favorite Songs (the songs favorited one by one: "Songs, though, I just shuffle
  them all up") and Your Favorite Albums (album after album, each in its order: "albums, I like to play full through
  in order"; Shuffle is there for those who want it), the albums row shown only when there are favorite albums and
  leading to the Albums tab. Radio Settings left Home's menu, since stations are the next phase; it stays on the
  Stations tab. Home's search shows five songs, Show All for the rest, then the albums, so both are in view.
- **A song tapped in a list plays that list (Reed, 2026-12-21):** "if you click on a song to play in any list the
  player should assume that you want to jump into that specific list at the song you clicked on." A favorite song
  plays Your Favorite Songs from it; a song of an album (on the Favorites screen or among search results) plays the
  album from it, and Play Album the album from the top; a song found by search plays the search's songs from it, as
  a list of its own ("Songs Matching"). Replaying from Recently Played after a list has ended plays those songs as a
  list ("Recently Played"). Each stops at its end, with the player's shuffle and repeat, and none falls into the radio
  any more. The radio still starts from its own card, from Play with nothing loaded, and from Recently Played while
  the radio itself is playing.

## Stations (Approved By Reed, 2026-12-21)

Reed's brief, 2026-12-21: a station is where the listener blends everything together, "a little dash of this, a
little dash of that, go heavy on the this, go light on the that." Create a station, choose its sources, tune how much
of each, and keep adding to it afterwards (a Christmas station that grows as Christmas songs turn up). He reviewed
mockups the same day and ruled on the points below; the mockups are a private canvas,
https://claude.ai/artifact/FQwGFpJnWbXxCoGtVCYEtQ (the tuning screens, the Stations tab, Add a Source, a playlist's
menu and Option B of removing a song are the approved ones).

### What A Station Is

- A station has a name, a list of **sources** and a **DeMu Only** switch. It plays forever, as the radio does today:
  rounds of all its songs, reshuffled each time, never the same song twice in a row, Play Less Often thinning it.
- **A source keeps up with itself.** A playlist that grows, favorites that change and a chart that moves are read
  again on the same schedule as today, so the station has the new songs the next time it comes around.
- **The OnlyBoosts Radio becomes a station** made of three sources: the chart's top 100 of the past year, Your
  Favorite Songs at twice as often, and For You. Today's Radio Settings become its editor: the chart period becomes
  the chart source's setting, "how often favorites play" becomes the favorites source's How Often, and Favorites
  Only is the same station with the chart and For You taken out. It is always there and cannot be deleted. (My
  recommendation, not a separate ruling.)

### Sources

| Source | How many songs | Which songs, when trimmed |
|---|---|---|
| OnlyBoosts Chart (past month, past year or all time) | A cutoff: the top 100, 500, 1,000 | Chart order |
| For You | Up to 100 | Strongest recommendations first |
| A playlist | A cutoff, or all | Most boosts first, sats breaking ties, then the curator's order (Reed) |
| Your Favorite Songs | All of them | Never trimmed |
| Your Favorite Albums | All their songs | Never trimmed |
| An album | All its songs | |
| Songs You Added | Each song added one at a time | |

- **The chart is offered to everyone**, so a brand-new listener always has something to build from (Reed). For You
  starts empty for a listener with no favorites or boosts, and says how to start it; the popular songs the website
  uses to fill an empty For You are left out, since the chart is its own source. (My recommendation; Reed pointed
  to the chart as the new listener's option.)
- **Later sources**, not in this round: Trending, a list OnlyBoosts maintains (ideas #34); an artist, once the app
  has artist pages; others as new data sets come along, which can be station sources without appearing anywhere else
  in the app (Reed).

### Tuning A Station

- Each source has **How Many Songs**, a slider that counts songs in steps (10, 20, 50, 100 and on up), never a
  percentage (Reed: the chart runs into the thousands), and **How Often Each Song Plays**: half as often, normal,
  twice or three times as often.
- **The pie is a readout, not a control.** A source's share is its songs times how often each plays, which is how
  favorites at twice as often already work. One song added counts as one song. Under the pie: the station's song
  count, about how long it plays before it starts over, and "Mostly Lightning Thrashes (95%)" when one source is
  over 70%.
- **The condensed layout** Reed approved: one row per source with its slider and share; a tap opens How Often, the
  ranking rule, the random switch and how soon a song comes back.
- **At most 10,000 songs a station.** Not shown anywhere; a change that would go past it says so plainly and stops
  at 10,000 (Reed: "hopefully people realize they shouldn't put 10,000 songs on a station"). The number is a guess
  to be checked on the phone while building. The 500-song pool limit of 2026-12-12 no longer applies to stations;
  the OnlyBoosts Radio keeps its present size unless the listener raises its sources.

### DeMu Only

- **The DeMu list, as Boost Me Bitch keeps it** (Reed: "let him curate that for us"). Its rule leaves out anything
  made or hosted by Wavlake, Fountain, Podhome or Epoch Radio, then removes feeds by hand; it changed twice in
  December, which is why the app follows the list rather than copying the rule.
- With the switch on, a song plays only if its album is on the list; the pie and counts show what is left.
- **Built 2026-12-22**: one switch for the whole station and every source, favorites included (Reed: "it would apply
  to all sources for that station"), in the editor's Left Out of This Station beside Don't Recommend and Removed From
  This Station (Reed: "it's kind of removing content"). A ranked source (the chart, a playlist, For You) takes the
  next song on the list. The list comes from OnlyBoosts' `/api/v1/demu`, read at most once a day and kept on the
  phone; with no copy and no answer, a DeMu Only station plays nothing and says why.
- **The phones never read Boost Me Bitch.** OnlyBoosts copies the list into its own index a few times a day and the
  app reads it from OnlyBoosts, so that site's rate limit is never hit and the list arrives with data the app already
  fetches. That copy is OB-back's and OB-web's work. Not yet checked: whether the list names albums the way the index
  does.

### Making And Growing Stations

- **The Stations tab**: every station with its Play button and a bar showing its mix, the OnlyBoosts Radio first,
  then a New Station card. Any station can be pinned to Home, where Pinned Stations already is.
- **New Station** opens the editor with Add a Source. **New Station From This** on a playlist, an album or a song
  starts one with that source already in it.
- **Add to Station**, in the ⋮ menu of a playlist, an album, a song row and the player, lists the stations and marks
  the ones it is already in. A song goes into that station's Songs You Added.
  Built 2026-12-21: the player's ⋮ (the song playing), a station button beside a playlist's or an album's heart and
  pin, and the long-press menu of playlist and album rows; song rows have no menu yet. One picker: a tap puts the item
  in or takes it out, New Station From This makes a station of it alone (named after it, editor opens). Songs You
  Added is a source like the others, its songs listed with Remove in its dropdown; adding a song removed from that
  station puts it back.
- Rename and delete from the editor's menu; deleting asks first. **Every station can be deleted, the OnlyBoosts Radio
  included** (Reed, 2026-12-21: "you can go down to 0 stations if that's what you want to do"). The radio is the
  station a phone starts with and nothing more; a deleted radio stays deleted. With no stations pinned, Home shows one
  line leading to the Stations tab, as it does for playlists and albums. Deleting the station playing hands over to
  the first station left, or, with none left, ends after the song playing.

### Removing A Song From A Station (Option B, Reed 2026-12-21)

- On a station's player, **Don't Recommend asks which**: Remove From This Station ("it still plays on your other
  stations") or Don't Recommend Anywhere ("never on any of your stations, and left out of For You"), or Cancel. The
  song skips once a choice is made. On a favorite, Don't Recommend Anywhere still asks about Favorites, as today.
- **Remove From This Station** is kept with the station. Its editor lists the removed songs with Put Back. A removed
  song in a ranked source is replaced by the next one down, as Don't Recommend does on the radio today.
- **Don't Recommend Anywhere** is today's private list, unchanged, still shared with the website.
- **Stations always honor Don't Recommend**; there is no per-station switch. **Playlists are unchanged**: the Skip
  Don't Recommend In Playlists setting stays (Reed considered removing it and decided to keep it).

### Where Stations Are Kept (Reed, 2026-12-21)

Reed: "People are going to spend a long time curating these things. They need to be backed up somewhere, and
they're going to expect that they'd show up when they log in on a new device." Approved the same day.

- **On the phone, and backed up to the Nostr account** of a listener who is logged in: every station (sources,
  tuning, color, pinned, songs removed from it) and Home's pinned playlists and albums. Private (NIP-44 to the
  listener's own key), kind 30078, shape agreed with OB-web: `onlyboosts:stations` (the list, deletions, pins) and
  `onlyboosts:station:<id>` (one per station; a tombstone once deleted). Plaintext capped at 40,960 bytes (the
  OnlyBoosts relay takes 65,536-byte events), which holds about 200 songs added one at a time per station; a
  station past that stays on the phone and the Account tab says so.
- **Two phones**: the newest change to a station wins; nothing is removed by being absent, only by a delete or an
  unpin; a station deleted on one phone is deleted on the other. A phone's starting station, untouched, never
  overwrites the account's.
- **Logging in** (Reed, 2026-12-21, after two OnlyBoosts Radios appeared on his test account): to an account with no
  backup yet, what the phone holds becomes its first backup. To an account that has one, the account's stations and
  pins replace the phone's, and the stations made on the phone before the login wait in Recently Deleted ("Made
  before you logged in") to be brought in if wanted. No question is asked.
- **When**: after a login, a few seconds after a change, and when the app comes back to the screen (at most once a
  minute, never putting the signer on screen). No timer.
- **Logged out**: everything works on the phone, and each save says it is on this phone only, with a way to log in.
- **Log Out** puts the phone back to the starting stations with nothing pinned (Reed: "when you log out, it should
  clear all your pinned stuff"); it asks first if anything has not reached Nostr. Logging in again brings it back.
- **Recently Deleted** (Reed agreed): a station deleted on either phone stays on the Stations tab for 30 days, to be
  restored on every phone.
- Still on the phone only: Default Boost Message, Skip Don't Recommend In Playlists and Play Less Often (its own
  question to Reed). The first two go to `onlyboosts:settings` under `app` in a later round, with OB-web.
- Reed will make the default stations before the build goes to the first testers.

### Data And Cost

What goes to OB-web as needs (OB-web maps them onto the API and measures the cost):

- **The chart, deeper.** Today the app reads the top 200 songs of a period in one request, kept six hours. A chart
  source of 1,000 or more needs more; OB-web says how deep and how often the D1 budget allows, and the slider's top
  step follows that.
- **DeMu.** A flag for each album from the copy of the DeMu list, delivered with data the app already reads, or one
  small list fetched once a day.
- **Playlist ranking.** Each playlist song already carries boosts and sats; OB-web confirms which period they cover.
- No change for For You (up to 100 songs already), playlists (500 songs a request, kept a day) or albums (read from
  the artist's own feed).

### How It Plays

- Each source's songs are gathered when the station starts and as each is refreshed; the station is shuffled from
  all of them. A big station is fed to the player a batch at a time, as playlists already are, not a whole round at
  once.

### Build Order

1. **The radio as a station.** The station model, the OnlyBoosts Radio rebuilt from its three sources with today's
   settings carried over, and its editor in the condensed layout. Nothing new for the listener to learn yet.
2. **New stations.** The Stations tab, New Station, Add a Source with every source above, Add to Station and New
   Station From This in the menus, Pin to Home, the 10,000-song limit.
3. **Removing a song from a station**, Option B, with the removed list and Put Back.
4. **DeMu Only**, once OB-web's data is on production. The chart's deeper cutoffs follow OB-web's answer.

Each step goes on the Pixel 6a before the testers.

## Library and Discover (Reed, 2026-12-23)

The bottom bar becomes Home, Stations, Discover, Library, Account. Playlists and Albums move into the Library, which
leaves room for Discover.

- **Library**: a Library heading with a button for each kind across the top, as YouTube Music's library has:
  Playlists, Albums, Artists, Songs (the four kinds the website has). Playlists and Albums are the former tabs as they
  were (Browse Playlists and Discover Albums at the top, then the favorites); Songs is built the same way (Reed,
  2026-12-23): Discover Songs at the top (Songs For You, then the top songs of the past year, as Discover Albums is
  built), then Favorite Songs, the songs favorited one by one, each with its heart and no pin. Discover Songs has a
  search box for songs only (Reed, 2026-12-23): OnlyBoosts' boosted songs, then Music Index's others; never albums, and
  not Podcast Index, which has no song search. Artists is built the same way: Discover Artists (the artists behind the
  member's favorite albums and songs, read off each album's feed, then the top artists of the past year, the site's
  /api/v1/publishers chart) above Favorite Artists, each with its heart (`podcast:publisher:guid`,
  as the site writes it); an artist's page lists their albums on OnlyBoosts, each opening its album. A playlist or an album opened from the Library takes the whole screen, with
  its own Back. Room is left for discovery rails in each kind later, without overdoing it, since Discover is its own tab.
  **My Playlists** (Reed, 2026-12-24): on Playlists, between Browse Playlists and Favorite Playlists, the playlists
  the member made, by the rule of the site's member page: the maker the directory names (`owner_npub`, the account a
  playlist made on Boost Me Bitch was made under, or the npub a feed declares). Read from the directory the app
  already holds, so no request of its own; a playlist made today shows once OnlyBoosts lists it and the phone's six-hour
  copy is read again.
- **Discover** (approved by Reed, 2026-12-23): rails of square cards under the search bar, which moved there from Home
  (Reed, 2026-12-24), as the website's home page.
  Each rail scrolls sideways and shows at most 20 cards. Reed's order since 2026-12-24: Charts, Discover Playlists,
  New and Noteworthy Music, Most Favorited Songs (added 2026-12-24 once OB-web's address was live; placed fourth, his to
  move), Recommended Songs, Recommended Albums, Recommended Artists, Top Songs From Your Nostr Follows. The three Recommended headings open their Library page (Discover Songs, Albums, Artists); Recommended
  Albums is Discover Albums' first two sections, Recommended Artists Discover Artists' first. The New and Noteworthy
  and follows headings open the whole list on a page of its own (the follows' with Play and Shuffle; no Add to
  Station for now, Reed's call the same day). A New and Noteworthy single plays its song from its card or row; an
  album opens. No All Time charts (Reed, 2026-12-24: the year is close enough). A chart's card is its own design (Reed, the same day: the number one's picture made a period's three
  cards look alike): the period's color, OnlyBoosts and the chart's name on it, the number one's picture small in its
  middle, and the number one named under it.
  **Back goes where the listener came from** (Reed, 2026-12-24): from a Library page a Recommended heading opened, Back
  returns to Discover, where it was scrolled, and the Library is left as it was; a jump to another tab (a Log In
  button) returns to that tab. As first planned:
  1. **Songs Recommended For You**: For You's songs; a tap plays them from that song.
  2. **Charts**: nine cards, songs, albums and artists (Reed, 2026-12-24: that order) for the past week, then the
     past month, then the past year. A card shows its chart's current number one. It opens like a playlist: the chart's name, then
     the ranked list. A song chart has Play, Shuffle and Add to Station and plays through once as a list; an artist or
     album chart is a list to browse, each row opening its artist or album (Reed: "your suggestion is fine").
  3. **Discover Playlists**.
  4. **New and Noteworthy Music**: music first boosted in the last 90 days, as on the site.
  5. **Top Songs From Your Nostr Follows**: by their boosts; logged in only.
  6. **Most Favorited Songs** (later): needs a count of favorites across public lists, which nothing collects yet
     (OB-back to collect, OB-web to serve). Only a list's public half can be counted.
  Rails 1 to 3 use data the app already reads; built 2026-12-23. The chart cards say Past Week, Past Month and Past
  Year: each is a rolling window, and the website's Weekly Chart (Monday to Sunday) can have another number one
  (OB-web). New and Noteworthy reads OB-web's /api/v1/discover/new-music and is hidden until it answers; the Nostr
  follows rail (built 2026-12-24) is a POST of the member's follows (kind 3, at most 5000), cached six hours.

## Logging In With a Pasted Key (Approved By Reed, 2026-12-22)

The next testers include at least one listener who does not use Amber, so the app accepts a pasted nsec as a second
way to log in. Amber stays first and stays the recommended way.

- **Account tab, logged out:** under Log In With Amber (or Get Amber), a row Paste Your Private Key. Its dialog says
  the key is kept on this phone, encrypted, never sent anywhere, and deleted by logging out, and that Amber is safer.
- **The paste box** hides the key and the keyboard does not learn it. A Paste button reads the clipboard; once the key
  is read, the clipboard is cleared if it still holds that key.
- **Before logging in** the key is checked and the account it opens is shown (name, picture, npub), so a wrong paste is
  caught. An npub and a password-protected key (ncryptsec) each get a plain message; ncryptsec is not accepted yet.
- **Logged in**, everything an Amber login does works the same (favorites, backup, boosts under your own name), with no
  signer prompts. The Account card says the key is kept on this phone.
- **Log Out** always asks first for this login, because it deletes the key from the phone.
- **Where the key lives:** encrypted with a key in the Android Keystore, in the app's no-backup folder (the same scheme
  as the wallet's connection string), never in saved screen state, never logged.
- Reed allowed a throwaway test key to write its own backup notes to the relays during testing (2026-12-22); boost
  notes were excluded.

Built 2026-12-22 on branch `nsec-login`. Not in this round: a remote signer link (NIP-46 "bunker"), Login with Google
(ideas #8, belongs with onboarding), and making a new account.

## Launch, Google Play and Android Developer Verification (Reed, 2026-12-19)

- **The rule.** On certified Android phones (nearly every phone sold with Google Play), an app installed from any
  source, Play, another store or a link, must come from a developer registered with Google. It has applied in
  Brazil, Indonesia, Singapore and Thailand since 2026-09-30; Google says everywhere else in "2027 and beyond", with
  no US date announced. An unregistered app needs Google's "advanced flow" (developer options, a restart, a one-day
  wait, then Install Anyway) or an install over USB. Phones without Google's certification, such as GrapheneOS, are
  not affected.
- **What registering is.** Two parts: the developer's identity (a government ID check), and each app's package
  name with the SHA-256 fingerprint of its signing certificate. For a package name already in use, an APK signed with
  the private key proves it is yours. A Play Console account registers apps both on and off Play.
- **The plan.** Before the rule reaches the US, Reed opens a Play Console account ($25, once per developer account,
  not per app) and registers `social.onlyboosts.app` with the release key (SHA-256 fingerprint starting
  85:76:24:05). OB Radio then installs normally from Zapstore, Obtainium and the tester page.
- **When it goes to Play.** Give Play App Signing our own release key (Play asks before the first open-testing or
  production release), so the Play copy and the Zapstore copy are the same app and nobody reinstalls to switch.
  A personal account made after 2023-11-13 must first run a closed test with at least 12 testers opted in for 14
  days; the invited testers can be part of it.
- **Status (2026-12-19).** Reed opened a Personal Play Console account (non-trader); identity verification is in
  review, then the phone number. Once approved: register `social.onlyboosts.app` and NWC Keys (`com.nwckeys`) for
  distribution outside Play. A Personal account shows the developer's legal name on Play, which Reed is not happy
  about; before the Play launch, weigh an Organization account (a business and a D-U-N-S number), to which apps can
  be transferred.
- **The stores themselves.** Zapstore's app and Obtainium are installed outside Play too. Obtainium's developers
  say they will not register; Zapstore's position was not public when checked (2026-12-19).

## Test Drops On Reed's Phone

- `scripts/drop.sh` builds the release APK of the version in `app/build.gradle.kts`, runs the tests and lint, checks
  the signing key and version, and copies it to `~/apk-builds/onlyboosts-radio/` (reachable from Reed's file app
  through this machine's home share). With `--publish --notes FILE` it also tags the commit and attaches the APK to
  a GitHub Release on this private repository, for Obtainium on his phone (Reed approved 2026-12-14; the first release was 1.0.0-rc3).
- Every drop bumps `versionCode` and `versionName` in a commit first. A drop installs over the last one and keeps
  the app's data because the key is the same; the final 1.0.0 must have a higher `versionCode` than every drop.
- **The invited testers' page** (2026-12-19): `drop.sh --publish` also runs `scripts/tester-upload.sh`, which puts the
  APK and the page (with Reed's install walkthrough video) in a private folder on the VPS, served by
  relay.onlyboosts.social under `/app/` (OB-back set it up). Testers follow it with Obtainium. The folder's name is
  in `~/.config/onlyboosts-app/tester-page.properties`, never in this repository.
- When the repository goes public, its releases and tags go public with it. Before then, decide whether to delete
  the test releases, and check what zsp would pick up from the repository's releases.
