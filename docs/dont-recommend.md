# Don't Recommend And Play Less Often

A design reviewed and accepted by OB-web (2026-12-12), with the changes in OB-web's Review below. Reed's decisions are fixed: the words are "Don't Recommend" and
"Play Less Often", never ban, block or mute; both are always private; they cover songs, albums, artists and
shows, never people; they apply to recommended feeds and radio picks only. "Unfollow too" is a checkbox,
unchecked by default.

## Scope

- **Don't Recommend** removes an entry from everything OnlyBoosts recommends: the app's radio picks and For You,
  and the site's recommended rails. It never hides anything the member chose themselves: their favorites, a show
  page they open, a search result.
- **Play Less Often** applies to radio picks: the entry sits out every other pass of the shuffle. It does not
  remove anything. The site may treat it as a lower rank in its rails, or ignore it.

## The Events

Two NIP-78 events, kind 30078, one per list:

| List | `d` tag |
|---|---|
| Don't Recommend | `onlyboosts:dont-recommend` |
| Play Less Often | `onlyboosts:play-less-often` |

The tags hold only `d` and `alt` (a plain-language description for clients that show unknown kinds). Every entry
is in `content`, NIP-44 encrypted to the member's own key; NIP-04 is never used. Nothing about what a member
dislikes is ever public, so there is no Public/Private setting and no visibility tag.

The plaintext is the same shape as the private half of a PC 2.0 Favorites list: a JSON array of tags, with `?`
written as `?` for NIP-55 signers.

```
[
  ["i", "podcast:guid:<albumOrShowGuid>", "podcast:item:guid:<itemGuid>"],   a song or an episode
  ["i", "podcast:guid:<albumOrShowGuid>"],                                    an album or a show
  ["i", "podcast:publisher:guid:<publisherGuid>"]                             an artist
]
```

Reusing the 10333 entry shape means the same identifiers, the same entry keys, and the same merge. The writer
runs the favorites merge on the plaintext (rule 3: keep what you hold, carry what another device added, drop
only what this device's baseline claims and no longer holds), with a per-device baseline, so two devices editing
the list do not undo each other. `medium` tags are not written; the identifiers are enough.

**An artist with no publisher guid.** Many music feeds have no `podcast:publisher`. For those, "Don't Recommend
this artist" is offered only when the artist has one; otherwise the app offers the album. Matching artists by
name is not attempted (two artists share names, and a name typed differently would silently fail).

## Reading And Writing

The same rules as the favorites list, ported from `favorites-read.js` and `favorites-sync.js`:

- A read is trusted at two relay answers; an untrusted read is never treated as an empty list, and nothing is
  written on it.
- The newest `created_at` wins, ties to the lowest id; `created_at` is `max(now, newest + 1)`.
- This device keeps its newest copy as a floor, and a list that lost at least 3 entries and more than half of
  itself is not written over until the member keeps it.
- A content this signer cannot open is never overwritten.
- The baseline is recorded only on a relay's `OK`.

Losing this list is far less harmful than losing favorites, but the cost of the guards is already paid, so the
app applies them anyway.

## The App

- Now Playing gets a menu with **Don't Recommend**: This Song, This Album, This Artist (when it has a publisher
  guid), and **Play Less Often**: This Song, This Album, This Artist. Choosing Don't Recommend on the playing
  song skips it at once.
- "Unfollow too": when the entry is also a favorite, a checkbox, unchecked, offers to remove it from favorites
  in the same action. It is a separate 10333 change through the favorites writer.
- The radio pool drops Don't Recommend entries before it fills to 100, so the next song on the chart takes the
  place (decided 2026-12-12). For You rows are filtered on the phone.
- Account gets a **Don't Recommend** list to review and undo entries.

## Questions For OB-web

1. Will the site read these two events (once it can decrypt the member's own lists) to filter its own rails, and
   should the site's settings section manage them, as Reed asked? If so, the format above is the contract
   between the two writers, and the site's merge is the reference for both.
2. Does `/api/v1/recommend` want an exclude list in its body, or should both clients keep filtering after the
   call? Filtering after the call returns fewer than `limit` rows when many are excluded.
3. Is there a reason to put Play Less Often in the same event as Don't Recommend (one event, two kinds of entry)
   rather than two? Two events keep each list's semantics simple and let a client that knows only one read it.

## OB-web's Review (2026-12-12)

Accepted, with these changes, which override anything above:

1. **Not the favorites merge.** A plain three-way set merge sharing the favorites entry keys:
   `result = (newest read ∪ my adds) − (my baseline − what I hold)`. Writers never write the legacy two-element
   item. Canonical order, so the plaintext is deterministic: artists, then feeds, then items, each sorted by key.
   OB-web writes the JS reference and shared vectors when the site side is built.
2. Read with `waitWhenEmpty`, as favorites do.
3. Size cap: 60,000 plaintext bytes (about 450 to 550 songs). Past it, refuse with "too-large" and say so; never
   drop old entries. Whether Play Less Often entries expire is Reed's call.
4. Wording: on music the checkbox reads **Also remove from Favorites**; "Also unfollow" only on a podcast show.
5. A song playing from favorites: Don't Recommend alone does not stop it, since favorites are never hidden. The
   menu should say so or lead with the remove-from-Favorites box (Reed's call).
6. Two writes, two outcomes: if the favorites change is refused, the Don't Recommend still saves and the screen
   says the Favorites change did not happen.
7. Relays: publish to the favorites publish set plus NIP-65 write relays; read from the favorites read set.

Answers: the site will read and manage Don't Recommend (the owner's rails, filtered in the browser; a manage row
in the account menu) once Reed says go; it will not read Play Less Often for now. Two events, not one.
`/api/v1/recommend` will take `exclude: { feeds, publishers }` (up to 500 each, never logged) after a deploy with
Reed's go; songs stay filtered on the phone, since a disliked song must never drop its album.

## Expiry and Favorites (Reed, 2026-12-12)

- **Play Less Often expires.** Reed named a week, a month and forever. The tap asks nothing and sets a month; the
  Account tab's list changes any entry to a week, a month or for good, or removes it. An expiry is stored inside
  the encrypted plaintext as its own tag, `["until", "<unix seconds>", <the entry's identifiers>]`, so an entry tag
  keeps the favorites shape exactly. Any writer drops an expired entry and its `until` tag. OB-web agreed this shape
  (2026-12-12): the `until` tag's identity is its entry's key; an `until` with no matching `i` tag is dropped on
  write; never a trailing element on the `i` tag (positions 2 and 3 already mean feed and item). The alt text
  "OnlyBoosts private list (encrypted)" is the same on both events.
- **Don't Recommend on a favorite** asks "Remove From Favorites Too?" (Remove From Favorites Too / Keep In
  Favorites). Two writes, two outcomes, said separately.
- **The radio:** Don't Recommend removes a song from the chart and For You; it also removes a song that is in the
  pool only through a favorite album, but never a song the member favorited by itself. Play Less Often entries
  sit out every other pass. Upcoming songs in the current pass that left the pool are dropped at once.

## The Settings Event, For Later (OB-web, 2026-12-12)

The app does not write `onlyboosts:settings` yet. When it does (boost amounts, stage 4), the site's contract is on
its branch `boost-amounts` (`assets/js/account-settings.js`, `scripts/test-account-settings.mjs`):

- **Top-level keys allowed:** theme, favoritesMode, updatedAt, boostAmounts, web, app. Any other key makes the site
  refuse the whole event. App-only settings go under `app`, which the site carries untouched.
- **Size and content:** plaintext 8 KB or less. **No secret of any kind** in `app` or `web` (or anywhere): no
  private key in any form, no Cashu token, no seed words, no wallet connection string. The site passes `app` and
  `web` whole and any page script can read them; its `nostr+walletconnect`/`nsec1` check is only a backstop.
- **boostAmounts:** 1 to 12 distinct ascending whole numbers (the site's gate lets up to 16 through and keeps 12), 21 to 5,000,000. A list with any invalid value is
  ignored whole, and the defaults [100, 333, 420, 2100, 3333, 6969] apply (OB-web, 2026-12-12).
- **Reading and carrying:** read with waitWhenEmpty before writing; never write over a copy that could not be read
  or opened; carry unknown keys.
- **Merging:** the device that changed a key wins, key by key, never the whole object.
- **Timestamps:** updatedAt = max(now, newest updatedAt + 1); created_at likewise.
- **Signing:** only a press writes, never opening the app.
- **Before signing any of the three events** (favorites, a private list, settings): the content must pass the NIP-44
  v2 shape check (`FavoritesWriter.looksLikeNip44`, matching the site's isNip44Payload).

## Play Less Often Stays On The Phone (Reed, 2026-12-12)

Play Less Often is no longer a Nostr event. It is kept on the phone (`LessOftenStore`, app-private storage excluded
from backup) and needs no signer. The `onlyboosts:play-less-often` event shape above is retired; a throwaway test
account published one before this change, and nothing reads it. Don't Recommend stays on the relays, because the
website uses it.
