// Generates test vectors from the website's shipped money code (main), so the app's Kotlin port
// is checked against the real thing rather than against my reading of it.
import { distributeSats, minBoostSats, friendlyError, isCleanDecline, sendableLimit, legErrorDetail } from './login-widget/src/lib/eb-pure.js'
import { bolt11AmountMsats, bolt11PaymentHash, LUD16_RE } from './login-widget/src/lib/bg-pure.js'
import { isLnurlOnlyAddress, nodePubkeyOf, parseKeysendResponse } from './login-widget/src/lib/ks-pure.js'
import * as EB from './login-widget/src/lib/externalBoostagram.js'
import { classifyLookup, classifyLookupError } from './login-widget/src/lib/paymentLookup.js'
import { isCleanPaymentDecline } from './login-widget/src/lib/utils.js'
import { keysendSupportOf } from './login-widget/src/lib/walletCaps.js'
import { splitGif, withGif, gifImetaTag, sliceWholeUrls, pickedGif } from './login-widget/src/lib/gif.js'
import { cleanBoostAmounts, addBoostAmount } from './assets/js/boost-amounts.js'
import { fromApiValue } from './assets/js/value-block.js'
import { episodeBoostLink } from './assets/js/episode-link.js'
import * as MS from './assets/js/mention-search.js'
import { writeFileSync } from 'node:fs'

let seed = 12345
const rnd = () => { seed = (seed * 1103515245 + 12345) % 2147483648; return seed / 2147483648 }
const ri = (a, b) => a + Math.floor(rnd() * (b - a + 1))

const out = {}

// distributeSats: integer and fractional weights, tiny and huge totals.
out.distribute = []
for (let n = 0; n < 300; n++) {
  const count = ri(1, 9)
  const frac = rnd() < 0.4
  const weights = Array.from({ length: count }, () => frac ? Math.round(rnd() * 10000) / 100 : ri(0, 100) || 1)
  const total = [21, 33, 100, 333, 1000, 2100, 3333, 6969, ri(21, 5000000)][ri(0, 8)]
  const recipients = weights.map((w) => ({ splitWeight: w }))
  const totalWeight = weights.reduce((a, b) => a + b, 0)
  out.distribute.push({ total, weights, totalWeight, sats: distributeSats(total, recipients, totalWeight).map((l) => l.sats) })
}

// Every split gets at least one sat (the site's one-sat-min, 174d0851). Its own generator, so the vectors
// after this block are unchanged: first the site's own 4,000-case set from test-song-boost.mjs (seed 7), then
// tiny and zero weights with totals around the number of splits.
{
  let s7 = 7
  const r7 = () => { s7 = (s7 * 1103515245 + 12345) % 2147483648; return s7 / 2147483648 }
  const push = (total, weights) => {
    const recipients = weights.map((w) => ({ splitWeight: w }))
    const totalWeight = weights.reduce((a, b) => a + b, 0)
    out.distribute.push({ total, weights, totalWeight, sats: distributeSats(total, recipients, totalWeight).map((l) => l.sats) })
  }
  for (let n = 0; n < 4000; n++) {
    const k = 1 + Math.floor(r7() * 12)
    const ws = Array.from({ length: k }, () => (r7() < 0.4 ? Math.round(r7() * 3 * 100) / 100 + 0.01 : Math.round(r7() * 100) + 1))
    push(Math.floor(r7() * 2000) + 1, ws)
  }
  const pick = (xs) => xs[Math.floor(r7() * xs.length)]
  const int = (a, b) => a + Math.floor(r7() * (b - a + 1))
  out.minBoost = []
  for (let n = 0; n < 600; n++) {
    const count = int(1, 40)
    const ws = Array.from({ length: count }, () => pick([0, 0, 0.01, 0.05, 0.1, 0.5, 1, 1, 2, 5, 25, 90, int(1, 100), Math.round(r7() * 10000) / 100]))
    if (!ws.some((w) => w > 0)) ws[0] = 50
    const live = ws.filter((w) => w > 0).length
    push(pick([Math.max(1, live - 1), live, live + 1, 21, 33, 50, 100, int(1, 400), int(21, 5000)]), ws)
    out.minBoost.push({ weights: ws, siteMinimum: 21, min: minBoostSats(ws.map((w) => ({ splitWeight: w })), 21) })
  }
}

// resolveNoteFigure: walk the edges.
out.figure = []
for (let n = 0; n < 400; n++) {
  const intended = [100, 333, 1000, 3333, ri(21, 100000)][ri(0, 4)]
  const paid = ri(0, intended)
  const unconf = ri(0, intended - paid)
  const legsTotal = ri(1, 8)
  const legsPaid = ri(0, legsTotal)
  const legsUnconfirmed = ri(0, legsTotal - legsPaid)
  const args = {
    paidSats: paid, intendedSats: intended, legsPaid, legsTotal, unconfirmedSats: unconf, legsUnconfirmed,
    walletPaidSats: rnd() < 0.3 ? ri(0, paid) : paid, attested: rnd() < 0.2, donation: rnd() < 0.05,
    choice: rnd() < 0.3 ? 'paid' : 'intended',
  }
  out.figure.push({ args, res: EB.resolveNoteFigure(args) })
}
// The 900 / 899 edge.
for (const paid of [899, 900, 901, 1000, 0]) {
  const args = { paidSats: paid, intendedSats: 1000, legsPaid: 1, legsTotal: 2, unconfirmedSats: 0, legsUnconfirmed: 0, walletPaidSats: paid, attested: false, donation: false, choice: 'intended' }
  out.figure.push({ args, res: EB.resolveNoteFigure(args) })
}

// Messages and text.
const texts = ['', 'hi', '  padded  ', 'é'.repeat(200), '🎸'.repeat(90), 'a'.repeat(299) + '🎸', 'x'.repeat(400),
  'line one\nline two', 'mix é 🎸 中文 ' .repeat(30), 'nostr:npub1' + 'q'.repeat(58) + ' great show']
out.clip = texts.map((t) => ({ t, out: EB.clipMessage(t), bytes: EB.utf8Bytes(t) }))
out.sender = ['', '  Reed  ', 'a\nb', '📱 phone', 'x'.repeat(60), 'tab\there', ' sep'].map((t) => ({ t, out: EB.sanitizeSenderName(t) }))

const gifUrl = 'https://gifs.nostr.build/20099e4e0b1d3f4c5a6b7c8d9e0f1a2b3c4d5e6f708192a3b4c5d6e7f8059051.gif'
out.gif = {
  url: gifUrl,
  withGif: [['', gifUrl], ['hello', gifUrl], ['hello', 'https://evil.example/x.gif'], ['  hi  ', '']].map(([t, u]) => ({ t, u, out: withGif(t, u) })),
  splitGif: ['hello\n' + gifUrl, gifUrl, 'hello', 'a\nb'].map((m) => ({ m, out: splitGif(m) })),
  imeta: [
    { gif: { url: gifUrl, width: 224, height: 126, format: 'gif' }, url: gifUrl },
    { gif: { url: gifUrl, width: 0, height: 126, format: 'webp' }, url: gifUrl },
    { gif: { url: gifUrl, width: 480, height: 270, format: 'webp' }, url: gifUrl },
  ].map((c) => ({ ...c, out: gifImetaTag(c.gif, c.url) })),
  slice: [['see https://example.com/long/path ok', 20], ['short', 50], ['abc https://a.b/c', 10], ['no links here at all', 7]].map(([t, n]) => ({ t, n, out: sliceWholeUrls(t, n) })),
}

out.comment = []
for (const msg of ['', 'Great track!', 'x'.repeat(280), 'hello\n' + gifUrl, '🎸'.repeat(70)]) {
  for (const allowed of [0, 100, 150, 200, 255, 500]) {
    out.comment.push({ msg, allowed, out: EB.buildLnurlComment({ descriptorUrl: '', message: msg, commentAllowed: allowed }) })
  }
}

out.boostagram = []
for (const c of [
  { legMsats: 33000, totalMsats: 333000, message: 'Great track!', senderName: 'Reed', senderPubkey: 'a'.repeat(64), showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'g-1', itemGuid: 'i-1', feedUrl: 'https://feed.example/rss', boostLink: '', recipientName: 'Artist', boostUuid: '00000000-0000-4000-8000-000000000000' },
  { legMsats: 1000, totalMsats: 21000, message: '', senderName: 'onlyboosts.social user', showTitle: 'A', episodeTitle: 'B', podcastGuid: 'g', itemGuid: 'i', feedUrl: 'https://f', recipientName: '', boostUuid: 'u' },
  { legMsats: 5000, totalMsats: 5000, message: 'é'.repeat(200), senderName: 'X', showTitle: 'T', podcastGuid: 'g', itemGuid: 'i', feedUrl: 'https://f', boostUuid: 'u', ts: 12.7 },
]) {
  const b = EB.buildBoostagram(c)
  out.boostagram.push({ args: c, json: JSON.stringify(b), tlv: EB.toTlvHex(b, { customKey: '696969', customValue: 'abc123' }), tlvNoPair: EB.toTlvHex(b, {}) })
}

out.note = []
for (const c of [
  { paidSats: 3333, legsPaid: 5, legsTotal: 5, message: 'Great track!', showTitle: 'The Album', episodeTitle: 'The Song', podcastGuid: 'feed-guid', itemGuid: 'item-guid' },
  { paidSats: 183, legsPaid: 4, legsTotal: 5, message: '', showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: 'ig' },
  { paidSats: 1000, legsPaid: 2, legsTotal: 2, message: 'loved it\n' + gifUrl, showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: 'ig', gif: { url: gifUrl, width: 224, height: 126, format: 'gif' }, mentionPubkeys: ['B'.repeat(64), 'b'.repeat(64), 'zz'] },
  { paidSats: 1234567, legsPaid: 1, legsTotal: 1, message: 'x', showTitle: '', episodeTitle: 'Only Song', podcastGuid: 'fg', itemGuid: 'ig' },
  { paidSats: 333, legsPaid: 3, legsTotal: 3, message: '', showTitle: 'signal', episodeTitle: 'signal', podcastGuid: '0e28f459-2cb7-5a73-8af6-9f594b6c54dd', itemGuid: '2572fc08-f5cd-4eff-8846-5b6f38c71e0d' },
  { paidSats: 420, legsPaid: 1, legsTotal: 1, message: 'hi', showTitle: 'Show', episodeTitle: 'Ep', podcastGuid: 'fg', itemGuid: 'https://bowlafterbowl.com/episodes/episode-469/' },
  { paidSats: 21, legsPaid: 1, legsTotal: 1, message: '', showTitle: 'Album', episodeTitle: '', podcastGuid: 'fg', itemGuid: 'ig' },
  // A song boosted on its own names its artist (OB-web, 2026-12-16): folded, trimmed, and only with a title and an item guid.
  { paidSats: 333, legsPaid: 3, legsTotal: 3, message: '', showTitle: 'signal', episodeTitle: 'signal', podcastGuid: '0e28f459-2cb7-5a73-8af6-9f594b6c54dd', itemGuid: '2572fc08-f5cd-4eff-8846-5b6f38c71e0d', artist: 'shy kids' },
  { paidSats: 100, legsPaid: 1, legsTotal: 2, message: 'yes', showTitle: 'Album', episodeTitle: ' Part\n\tone\u00a0 ', podcastGuid: 'fg', itemGuid: 'ig', artist: '\u2003shy\r\nkids\ufeff' },
  { paidSats: 100, legsPaid: 1, legsTotal: 1, message: '', showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: 'ig', artist: ' \n ' },
  { paidSats: 100, legsPaid: 1, legsTotal: 1, message: '', showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: '', artist: 'shy kids' },
  { paidSats: 100, legsPaid: 1, legsTotal: 1, message: '', showTitle: 'Album', episodeTitle: '  ', podcastGuid: 'fg', itemGuid: 'ig', artist: 'shy kids' },
]) {
  // The link the site's boost surfaces pass as `bmbUrl`. The app builds only the /episode/ branch: every song
  // it plays has a title, and it never writes a Boost Me Bitch link, so an untitled case gets none.
  const link = episodeBoostLink({ itemGuid: c.itemGuid, title: c.episodeTitle, podcastGuid: c.podcastGuid })
  const bmbUrl = link && link.startsWith('https://onlyboosts.social/episode/') ? link : undefined
  const t = EB.buildExternalNoteTemplate({ ...c, bmbUrl })
  out.note.push({ args: c, content: t.content, tags: t.tags })
}

// episodeBoostLink's /episode/ branch: item guids are opaque (some are URLs), so the encoding must match
// encodeURIComponent exactly.
out.episodeLink = []
for (const itemGuid of [
  '2572fc08-f5cd-4eff-8846-5b6f38c71e0d', 'https://bowlafterbowl.com/episodes/episode-469/', "a b~c(d)e*f!g'h", 'ü/ñ?x=1&y=2#z',
  '  padded  ', 'plus+and%percent', '😀 emoji', '',
]) {
  for (const title of ['Song', '', '  ']) {
    const link = episodeBoostLink({ itemGuid, title, podcastGuid: 'fg' })
    out.episodeLink.push({ itemGuid, title, url: link && link.startsWith('https://onlyboosts.social/episode/') ? link : null })
  }
}

// Bolt11: synthetic invoices (checksum is not verified by either side; the walk is what is tested).
const CHARSET = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l'
const words = (n) => Array.from({ length: n }, () => CHARSET[ri(0, 31)]).join('')
const len2 = (n) => CHARSET[(n >> 5) & 31] + CHARSET[n & 31]
out.bolt11 = []
for (let n = 0; n < 40; n++) {
  const hrpAmt = ['2500u', '10n', '1m', '20p', '25p', '', '333', '1500u', '0u'][ri(0, 8)]
  const before = rnd() < 0.5 ? 'd' + len2(10) + words(10) : ''  // a description tag first, sometimes
  const ph = rnd() < 0.9 ? 'p' + len2(52) + words(52) : 'p' + len2(51) + words(51)
  const inv = 'lnbc' + hrpAmt + '1' + words(7) + before + ph + 's' + len2(52) + words(52) + words(104) + words(6)
  out.bolt11.push({ inv, hash: bolt11PaymentHash(inv), amount: bolt11AmountMsats(inv) })
}
out.bolt11.push({ inv: 'lntb100u1xyz', hash: bolt11PaymentHash('lntb100u1xyz'), amount: bolt11AmountMsats('lntb100u1xyz') })

out.decline = ['FAILURE_REASON_NO_ROUTE', 'FAILURE_REASON_TIMEOUT', 'FAILURE_REASON_ERROR', 'INSUFFICIENT_BALANCE: not enough', 'Payment rejected by user',
  'NOT_IMPLEMENTED: pay_keysend', 'method not found', 'invoice expired', 'reply timeout', 'Nip47ReplyTimeoutError', 'unable to find route',
  'FAILURE_REASON_INCORRECT_PAYMENT_DETAILS', 'some other thing', ''].map((m) => ({
  m, clean: isCleanDecline(m), cleanPayment: isCleanPaymentDecline(m), friendly: friendlyError(m),
}))
out.limits = [[{ minSendable: 1000, maxSendable: 0 }, 16], [{ minSendable: 10000, maxSendable: 100000000 }, 5], [{ minSendable: 1000, maxSendable: 50000 }, 100],
  [{ minSendable: 1000, maxSendable: 100000000 }, 100], [{ minSendable: 5000, maxSendable: 1000 }, 3], [{}, 10]].map(([meta, sats]) => {
  const e = sendableLimit(meta, sats); return { meta, sats, kind: e ? e.unpayable : null, text: e ? e.message : null }
})
out.lookup = [{ state: 'settled' }, { state: 'FAILED' }, { state: 'pending' }, { state: 'accepted' }, { settled_at: 5 }, { preimage: 'a'.repeat(64) }, { preimage: 'xyz' }, {}, null, { state: 'weird' }].map((r) => ({ r, out: classifyLookup(r) }))
out.lookupErr = [{ code: 'NOT_IMPLEMENTED' }, { code: 'restricted' }, { code: 'NOT_FOUND' }, { message: 'failed validation' }, { message: 'unknown method x' }, { message: 'timeout' }].map((e) => ({ e, out: classifyLookupError(e) }))
out.keysendDoc = [
  { status: 'OK', pubkey: '03' + 'a'.repeat(64), customData: [{ customKey: '696969', customValue: 'abc' }] },
  { pubkey: '02' + 'B'.repeat(64), customKey: '7629169', customValue: 'v' },
  { pubkey: '04' + 'a'.repeat(64) }, { status: 'ERROR', pubkey: '03' + 'a'.repeat(64) }, [1, 2],
  { destination: '03' + 'c'.repeat(64), customData: [{ customKey: 'abc', customValue: 'x' }, { customKey: '5', customValue: ' ' }, { customKey: ' 112111100 ', customValue: ' wal_x ' }] },
  { nodeId: '03' + 'd'.repeat(64), customKey: '696969' },
].map((d) => ({ d, out: parseKeysendResponse(d) }))
out.nodePubkey = ['03' + 'a'.repeat(64), '03' + 'A'.repeat(64) + '@host.onion:9735', ' 02' + 'b'.repeat(64) + ' ', 'zz', '03' + 'a'.repeat(63)].map((a) => ({ a, out: nodePubkeyOf(a) }))
out.lnurlOnly = ['x@fountain.fm', 'x@FOUNTAIN.FM.', 'x@pay.fountain.fm', 'x@notfountain.fm', 'x@getalby.com', 'nope'].map((a) => ({ a, out: isLnurlOnlyAddress(a) }))
out.lud16 = ['reed@getalby.com', 'a.b+c@x.io', '@x.com', 'a@b', 'a@-x.com', 'a@x..com', 'A@Sub.Domain.COM', 'a b@x.com'].map((a) => ({ a, ok: LUD16_RE.test(a) }))
out.keysendSupport = [null, [], ['pay_invoice'], ['pay_invoice', 'pay_keysend']].map((m) => ({ m, out: keysendSupportOf(m) }))
out.amounts = {
  clean: [[100, 333], [333, 100, 100], [20], [21], [5000001], [1.5], [], Array.from({ length: 13 }, (_, i) => 100 + i), 'x', [5000000, 21]].map((v) => ({ v, out: cleanBoostAmounts(v) })),
  add: [[[100], '200'], [[100], ''], [[100], '2,100'], [[100], '20'], [[100], '5000001'], [[100], '100'], [Array.from({ length: 12 }, (_, i) => 100 + i), '5'], [[500, 100], ' 300 ']].map(([l, t]) => ({ l, t, out: addBoostAmount(l, t) })),
}

// ── /api/value → splits (value-block.js#fromApiValue): who a boost pays.
const R = (o) => ({ name: 'A', type: 'lnaddress', address: 'a@b.com', split: 50, ...o })
const valueCases = [
  { value: { recipients: [R({}), R({ name: ' Node ', type: 'node', address: ' 03' + 'ab'.repeat(32) + ' ', split: 50, customKey: '696969', customValue: 'xyz' })] }, level: 'episode' },
  { value: { recipients: [R({ split: '18' }), R({ split: ' 80 ' }), R({ split: '0x10' }), R({ split: '1e1' }), R({ split: '5d' }), R({ split: '' }), R({ split: 'abc' }), R({ split: '-3' }), R({ split: 0 }), R({ split: 0.5 }), R({ split: 'Infinity' }), R({ split: '.5' }), R({ split: '5.' }), R({ split: '+7' }), R({ split: '1_0' })] } },
  { value: { recipients: [R({ type: 'keysend' }), R({ type: 'Node' }), R({ address: '   ' }), R({ address: '' }), R({ customKey: '696969' }), R({ customKey: '', customValue: 'v' }), R({ customKey: 7, customValue: 'v' })] } },
  { value: { recipients: [] } },
  { value: null, reason: 'feed not found in Podcast Index' },
  { value: { recipients: [R({ split: 0 })] } },
  { value: { recipients: [R({ name: undefined })] }, level: '' },
  {},
]
out.value = valueCases.map((resp) => {
  const r = fromApiValue(resp)
  return { body: JSON.stringify(resp), out: r && { level: r.level, totalWeight: r.totalWeight, recipients: r.recipients.map(({ name, type, address, splitWeight, customKey, customValue }) => ({ name, type, address, splitWeight, customKey: customKey ?? null, customValue: customValue ?? null })) } }
})

// ── @mentions (mention-search.js, docs/mentions.md) ─────────────────────────────────────────────────────
// Fictional people only. Their own number source, so the cases above keep the seeds they had.
let mseed = 777
const mhex = () => Array.from({ length: 32 }, () => { mseed = (mseed * 1103515245 + 12345) % 2147483648; return (mseed >> 8) & 255 })
  .map((b) => b.toString(16).padStart(2, '0')).join('')
const [PA, PB, PC, PD, PE] = [mhex(), mhex(), mhex(), mhex(), mhex()]
const NA = MS.npubEncode(PA), NB = MS.npubEncode(PB)
// A bech32 encoder for the shapes the module only decodes (nprofile, note), straight from BIP-173.
const B32 = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l'
function b32(hrp, bytes) {
  const G = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3]
  const pm = (v) => { let c = 1; for (const x of v) { const t = c >>> 25; c = ((c & 0x1ffffff) << 5) ^ x; for (let i = 0; i < 5; i++) if ((t >>> i) & 1) c ^= G[i] } return c }
  const w = []; let acc = 0, bits = 0
  for (const b of bytes) { acc = (acc << 8) | b; bits += 8; while (bits >= 5) { bits -= 5; w.push((acc >> bits) & 31) } }
  if (bits > 0) w.push((acc << (5 - bits)) & 31)
  const he = [...[...hrp].map((c) => c.charCodeAt(0) >> 5), 0, ...[...hrp].map((c) => c.charCodeAt(0) & 31)]
  const mod = pm([...he, ...w, 0, 0, 0, 0, 0, 0]) ^ 1
  return `${hrp}1` + w.map((x) => B32[x]).join('') + Array.from({ length: 6 }, (_, i) => B32[(mod >>> (5 * (5 - i))) & 31]).join('')
}
const hexBytes = (h) => h.match(/../g).map((x) => parseInt(x, 16))
const relay = [...'wss://relay.example.com'].map((c) => c.charCodeAt(0))
const NPROFILE_B = b32('nprofile', [1, relay.length, ...relay, 0, 32, ...hexBytes(PB)])
const NPROFILE_SHORT = b32('nprofile', [0, 31, ...hexBytes(PB).slice(0, 31)])
const NOTE_A = b32('note', hexBytes(PA))
const BAD_NB = NB.slice(0, -1) + (NB.endsWith('q') ? 'p' : 'q')

const prof = (p) => ({ pubkey: p.pubkey ?? '', npub: p.npub ?? (p.pubkey ? MS.npubEncode(p.pubkey) : ''), name: p.name ?? '', displayName: p.displayName ?? '', nip05: p.nip05 ?? '' })
const picked = ['ann', 'Lou Ann']
const isPicked = (l) => picked.includes(l)
const k0 = (pk, meta) => ({ kind: 0, pubkey: pk, content: typeof meta === 'string' ? meta : JSON.stringify(meta) })

out.mentions = {
  npub: [PA, PB, PA.toUpperCase(), 'nothex', ''].map((h) => ({ hex: h, out: MS.npubEncode(h) })),
  fromNpub: [NA, NB, NB.toUpperCase(), NPROFILE_B, NPROFILE_SHORT, NOTE_A, BAD_NB, 'npub1abc', 'npub1', '', ' ' + NA, NA + 'q', 'x'.repeat(1100)]
    .map((id) => ({ id, out: MS.pubkeyFromNpub(id) })),
  queryAt: [
    ['@re', 3], ['hi @re', 6], ['(@re', 4], ['"@re', 4], ['“@re', 4], ['‘@re', 4], ["'@re", 4], ['[@re', 4], ['line\n@re', 8],
    ['hi @re', 6], ['x　@ab', 5], ['tab\t@ab', 7], ['ann@example.com', 15], ['foo@bar', 7], ['é@re', 4], ['@', 1], ['', 0],
    ['@ann lee', 8], ['@lou ann the w', 14], ['@a b c d e', 10], ['@a b c d', 8], ['@' + 'x'.repeat(41), 42], ['@' + 'x'.repeat(40), 41],
    ['@ foo', 5], ['@ foo', 5], ['@ann\nhi', 8], ['@ann\r', 5], ['@ann\tx', 6], ['@ann@x', 6], ['@re and more', 3], ['@re and more', 12],
    ['@re and more and so', 19], ['@ab', 10], ['@ab', -1], ['a @b @c', 7], ['@🎸x', 4],
  ].flatMap(([t, c]) => [
    { t, c, picked: false, out: MS.mentionQueryAt(t, c) },
    { t, c, picked: true, out: MS.mentionQueryAt(t, c, { isPicked }) },
  ]).concat([
    ['@ann', 4], ['@ann ', 5], ['@ann hello there', 16], ['@Lou Ann rocks', 14], ['@anna', 5], ['@Lou A', 6], ['@lou ann', 8],
  ].map(([t, c]) => ({ t, c, picked: true, out: MS.mentionQueryAt(t, c, { isPicked }) }))),
  insert: [
    ['hi @re', 3, 6, 'ann'], ['@re there', 0, 3, 'ann'], ['@re, ok', 0, 3, 'ann'], ['@re x', 0, 3, 'ann'], ['@re', 0, 3, 'Lou Ann'],
    ['a @re  b', 2, 5, 'ann'], ['@re\nnext', 0, 3, 'ann'],
  ].map(([t, start, end, label]) => ({ t, start, end, label, out: MS.insertMention(t, { start, end }, label) })),
  label: [
    { name: 'ann', displayName: 'Ann L', pubkey: PA }, { name: '', displayName: 'Lou  Ann', pubkey: PA }, { name: '', displayName: '', pubkey: PA },
    { pubkey: PB }, { name: ' x'.repeat(30), pubkey: PA }, { name: ' ann ', pubkey: PA }, { name: 'a\nb\tc', pubkey: PA },
    { name: '', displayName: '', pubkey: '' },
  ].map((p) => ({ p: prof(p), out: MS.mentionLabel(prof(p)) })),
  map: [
    { picks: [{ name: 'ann', pubkey: PA }], texts: ['hi @ann and @anna, @ann!', 'email me@ann.com', '@annétait', 'é@ann', '_@ann', '@ann_', '(@ann)', '@ann🎸', '@Ann'] },
    { picks: [{ name: 'ann', pubkey: PA }, { name: 'ann', pubkey: PB }, { name: 'ann', pubkey: PA.toUpperCase() }], texts: [`@ann_${NB.slice(5, 9)} @ann`] },
    { picks: [{ name: 'ann', pubkey: PA }, { name: 'anna', pubkey: PB }], texts: ['@anna @ann', '@ann @anna'] },
    { picks: [{ name: 'a.n+n(d)', pubkey: PA }], texts: ['@a.n+n(d) x', '@aXn+n(d)'] },
    { picks: [{ name: '', displayName: 'Lou Ann', pubkey: PB }], texts: ['yo @Lou Ann yo', 'yo @Lou Annie'] },
    { picks: [], texts: [`@${NB}`, `see ${NA} and nostr:${NB}`] },
    { picks: [{ name: 'ann', pubkey: PA }, { name: 'bo', pubkey: PB }, { name: 'cy', pubkey: PC }, { name: 'di', pubkey: PD }, { name: 'ed', pubkey: PE }],
      texts: ['@ann @bo @cy @di thanks for this one', '@ann @bo @cy @di @ed ' + 'x'.repeat(10), 'great '.repeat(30) + '@ann @bo'] },
  ].map((c) => {
    const m = MS.createMentionMap()
    const labels = c.picks.map((p) => m.label(prof(p)))
    return { picks: c.picks.map(prof), labels, size: m.size, texts: c.texts.map((t) => { const e = m.expand(t); return { t, out: e, bytes: EB.utf8Bytes(e.trim()) } }) }
  }),
  normalise: [`see @${NB}`, `see ${NB}`, `see nostr:${NB}`, NB, `https://njump.me/${NB}`, `@${BAD_NB}`, `@${NB.toUpperCase()}`, `x:${NB}`, `a@${NB}`,
    `${NB}x`, `${NB}_`, `(${NB})`, `${NA} ${NB}`, `/${NB}`, `é${NB}`].map((t) => ({ t, out: MS.normaliseNpubs(t) })),
  mentioned: [
    `a nostr:${NA} b nostr:${NPROFILE_B} c nostr:${NA} d nostr:${BAD_NB}`, '', `nostr:${NOTE_A}`, `NOSTR:${NA.toUpperCase()}`, `@${NA}`,
    `nostr:${NPROFILE_SHORT}`, `x nostr:${NB}, nostr:${NA}.`,
  ].map((t) => ({ t, out: MS.mentionedPubkeys(t) })),
  rank: [
    [k0(PA, { name: 'a' }), k0(PB, { name: 'b' }), k0(PC, { name: 'c' }), k0(PD, { name: 'd' }),
      { kind: 10000133, tags: [], content: JSON.stringify({ [PA]: 5, [PB]: 50, [PC]: 50 }) }],
    [k0(PA, { name: 'a' }), k0(PB, { name: 'b' }), { kind: 10000133, tags: [['p', PA]], content: JSON.stringify({ followers_count: 7 }) },
      { kind: 10000133, tags: [], content: JSON.stringify({ [PB]: { followers_count: 70 } }) }],
    [k0(PA, { name: ' a ', display_name: ' Ann A ', picture: 'javascript:alert(1)', nip05: ' a@example.com ' }), k0(PA, { name: 'a2' }), k0('nope', { name: 'x' }),
      { kind: 10000133, tags: [], content: 'not json' }],
    [k0(PA.toUpperCase(), { name: 'up', picture: 'https://img.example/a.png' }), k0(PB, 'not json'), k0(PC, 'null'), k0(PD, { name: 5, display_name: ['x'], picture: 'ftp://x/y' }),
      { kind: '0', pubkey: PE, content: '{"name":"e"}' }, { kind: 10000133, tags: [], content: JSON.stringify({ [PB]: 2.5, [PD]: '9' }) }],
    [k0(PA, { name: 'a', picture: 'HTTPS://IMG.EXAMPLE/B.PNG' }), k0(PB, { name: 'b', picture: 'https://' }), { kind: 10000133, tags: [['p', PB]], content: '{"followers_count":"3"}' }],
    [],
  ].map((events) => ({ events, out: MS.rankSearchEvents(events) })),
  spaced: [
    [{ name: 'zebra9', displayName: 'Lou Double A' }, 'lou d'], [{ name: 'louann', displayName: '' }, 'Lou Ann'],
    [{ name: '', displayName: '', nip05: 'lou.ann@example.com' }, 'lou ann'], [{ name: 'Iris' }, 'lou a'], [{ name: 'x' }, '  '],
    [{ name: 'ÉLan' }, 'é la'],
  ].map(([p, q]) => ({ p: prof(p), q, out: MS.matchesSpacedQuery(prof(p), q) })),
  followers: [38, 2233, 1000, 1500000, null, 999, 999999, 1050, 1250, -1, 0, 12.5, 1e9, 2_049_999].map((n) => ({ n, out: MS.formatFollowers(n) })),
  emoticon: [[':)', 2], ['great show :)', 13], ['great show :-)', 14], ['yes :) and more', 6], ['line\n:)', 7], ['f(x:)', 5], ['great show :) ', 14],
    ['great show :)', 11], [':(', 2], [';)', 2], [':', 1], ['', 0], ['great show 🙂', 12], ['a :)', 4], [':)\n', 3], [':-)', 3], ['x :)', 99]]
    .map(([t, c]) => ({ t, c, out: MS.emoticonAt(t, c) })),
}

// The note, the LNURL comment and the whole-link cut, with mentions in the message.
for (const c of [
  { paidSats: 500, legsPaid: 2, legsTotal: 2, message: `thanks nostr:${NA} and nostr:${NB}!`, showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: 'ig' },
  // Over the 300 bytes once expanded: the note's text is clipped like any message; the p tags are the whole message's.
  { paidSats: 100, legsPaid: 1, legsTotal: 3, message: MS.createMentionMap().expand(''), showTitle: 'Album', episodeTitle: 'Song', podcastGuid: 'fg', itemGuid: 'ig' },
]) {
  if (!c.message) {
    const m = MS.createMentionMap()
    for (const [name, pubkey] of [['ann', PA], ['bo', PB], ['cy', PC], ['di', PD], ['ed', PE]]) m.label(prof({ name, pubkey }))
    c.message = m.expand('loved it @ann @bo @cy @di @ed ' + 'so good '.repeat(4))
  }
  c.mentionPubkeys = MS.mentionedPubkeys(c.message)
  const link = episodeBoostLink({ itemGuid: c.itemGuid, title: c.episodeTitle, podcastGuid: c.podcastGuid })
  const t = EB.buildExternalNoteTemplate({ ...c, bmbUrl: link })
  out.note.push({ args: c, content: t.content, tags: t.tags })
}
for (const msg of [`hi nostr:${NA} great`, `nostr:${NA}`, `two nostr:${NA} nostr:${NB}`, `see nostr:${NPROFILE_B} ok`]) {
  for (const allowed of [5, 10, 20, 69, 70, 72, 75, 80, 140, 145]) {
    out.comment.push({ msg, allowed, out: EB.buildLnurlComment({ descriptorUrl: '', message: msg, commentAllowed: allowed }) })
  }
}
out.gif.slice.push(...[[`hi nostr:${NA} there`, 10], [`hi nostr:${NA} there`, 72], [`hi nostr:${NA} there`, 73], [`nostr:${NA} x`, 70],
  [`a https://x.example/p b`, 22], [`a nostr:x yz`, 12]].map(([t, n]) => ({ t, n, out: sliceWholeUrls(t, n) })))

writeFileSync(process.argv[2], JSON.stringify(out, null, 1))
console.log('ok', Object.fromEntries(Object.entries(out).map(([k, v]) => [k, Array.isArray(v) ? v.length : Object.keys(v).length])))
