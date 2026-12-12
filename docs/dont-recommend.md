# Don't Recommend And Play Less Often

A design for OB-web's review (2026-12-12). Reed's decisions are fixed: the words are "Don't Recommend" and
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
