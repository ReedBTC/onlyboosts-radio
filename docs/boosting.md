# Boosting (Stage 4)

Planned 2026-12-12; awaiting Reed's approval. `~/onlyboosts-web/docs/money-paths.md` is the authority; this file
records what OB-web settled for the app on 2026-12-12.

## The Value Call

`GET /api/value?podcastGuid=<feed guid>&feedUrl=<feed url>&guid=<item guid>`, once per boost, never per play. Not
`song=` (that is a song inside an episode's time split and needs `at=`). Answer: `{ level, source, value: { model,
recipients } }` or `{ value: null }` when nothing is payable. Cached 600 s at the edge.

## The Note

Match `buildExternalNoteTemplate` (`login-widget/src/lib/externalBoostagram.js`, main). Tags, in order:

- `t boost`, `t podcast`, `t boostagram`, `t value4value`
- `client <app name>`
- `r <song page>`, when the song has a title (OB-web, 2026-12-15)
- `i podcast:guid:<feed guid>`, `k podcast:guid`
- `i podcast:item:guid:<item guid>`, `k podcast:item:guid`
- `amount <msats>`, the figure `resolveNoteFigure` returns and nothing else

No second song pair, no `q` (no summary receipt), no `p` beyond mentions. Body: banner URL; `⚡Just boosted N
sats 📱 via <app name>`; `⚠️ x of y splits paid` only under the 90% floor; `💬 "<message>"` if any; blank line;
`🎙️ <feed title> • <track title>`; the song page's URL.

The song page is the `/episode/` branch of `assets/js/episode-link.js#episodeBoostLink`:
`https://onlyboosts.social/episode/<encodeURIComponent(item guid)>`, the same string in the body and the `r` tag.
OB-web's 2026-12-12 answer ("`r`: only for a BMB link") predates that link's move to the site's own page; on
2026-12-15 OB-web cleared the app to carry it. The app never writes the Boost Me Bitch fallback: no title, no link.
The site's boost cards trim this template to the booster's words once `instant-boosts` merges (ob-v459). The site's ingest and sign-boost validators pin the site's own client and will
refuse this note, correctly.

## The Boostagram's Link

A keysend split's boostagram carries the same song page as `boost_link`, as the site's does, and none where the note
has none (OB-web, 2026-12-15). It spends onion bytes: the final hop's records share 1,300 bytes with the route, and a
boostagram that does not fit fails the leg rather than being cut. The app's boostagram is the site's field for field
(`url` is the feed URL); only `app_name` differs, 6 bytes longer. `docs/money-paths.md` on the site has the
measurement. Count `boost_link` in any byte budget the app adds.

## Client Id

The collector slugifies the NIP-89 `client` tag (`"OnlyBoosts Radio"` → `onlyboosts-radio`); nothing must be
registered. A display label needs Reed's OK on the name, then OB-web briefs OB-back (`clients.py` DISPLAY_NAMES,
`client-label.js`, `APP_CLIENTS` in `year-charts.js`). Not aliased to `onlyboosts`.

## Keysend Upgrade

The app may read `/.well-known/keysend/<name>` and `/.well-known/lnurlp/<name>` directly. Port `keysendLookup.js`
exactly: strict pubkey, routing pair whole or not at all, `LNURL_ONLY_DOMAINS = ['fountain.fm']` exact-or-parent,
the wallet asked first, a clean decline falls back to the invoice, the invoice amount checked before paying.

## What The App Does Not Have

- No BoostBox (tier two lost); never call tardbox or `/api/boostbox`.
- No summary receipt, so Fountain shows no figure.
- No site-signed note: **v1 notes are for a signed-in member only**.
- No edge ingest: boosts appear on the collector's cadence, about two minutes.

## Boost Amounts

Read-only in v1: `boostAmounts` from `onlyboosts:settings`, cleaned per the contract, else the defaults
[100, 333, 420, 2100, 3333, 6969]. Do not write the settings event until OB-web says `boost-amounts` is on main.

## Boosted Songs In The Pool

`GET /api/v1/boosts?booster=<pubkey>&since=<last fetch>&limit=200`, paging on `next_cursor`, at most once a day per
member. Keep only items whose feeds are known music. Joining the pool is Reed's call.

## Auto Boost Records

Since rc31 (Reed, 2027-01-01), an auto boost that went through can also be kept on Nostr as a kind 3369 record, the
"quiet record" of PC20-Nostr's `nip-value-playback-events.md` (updated 2026-12-30). The spec is the authority; the
code is `boost/QuietRecord.kt` (the event), `QuietRecorder.kt` (waiting, signing, sending) and `QuietRecords.kt`
(the signer and relays).

- **Off until the listener turns it on** (Auto Boosts on Nostr, in the Auto Boost settings, after a dialog). It rides the
  Nostr backup with the other auto boost settings; logging out turns it off and drops what waits.
- **Only under the listener's own key**, only for the account that paid, never logged out or under a look-only login.
  No app-signed anonymous record: the app has no key of its own (a later job for the site, on the pre-launch list).
- **One record per auto boost**, never per split; `amount` is the millisats that settled. No record when any split is
  not known either way, or when nothing settled.
- **No `p`, no boost `t` tags, no text**: no feed shows it and nobody is notified.
- **The signer is asked only with the app on screen**, at most once a record and once a session; one "no" drops what is
  still unsigned. A record that didn't land is sent again as the same signed event.
- **Relays**: the listener's NIP-65 write relays, OnlyBoosts' relay (OB-back's policy takes kind 3369 since
  2027-01-01), Primal, Damus and nos.lol; never relay.fountain.fm ("kinds not supported").
- **Nothing reads them yet.** OB-web and OB-back may count them later (the spec's "If you only read").
