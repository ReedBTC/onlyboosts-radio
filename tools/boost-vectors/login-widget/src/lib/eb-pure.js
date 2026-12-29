import { isCleanPaymentDecline } from './utils.js'

export function distributeSats(totalSats, recipients, totalWeight) {
  const legs = recipients.map((r, index) => ({ recipient: r, index, sats: 0 }))
  const weightOf = (l) => (l.recipient.splitWeight > 0 ? l.recipient.splitWeight : 0)
  const live = legs.filter((l) => weightOf(l) > 0)
  /* ⚠️ EVERY SPLIT GETS AT LEAST ONE SAT (Reed, 2026-12-27): "I want that
   * podcast to be able to always have the split", a boost bot's 1% on the
   * host's side of a song included. A split whose share works out under one
   * sat is pinned at 1, and what is left (the amount less one sat per pinned
   * split) is divided by weight over the rest, again until none of the rest
   * falls under one sat. So the legs still sum to `totalSats` exactly. A boost
   * smaller than its number of splits cannot give each one a sat; the modal
   * refuses one (`minBoostSats`), and any other caller keeps the old rule, where
   * a share under a sat is zero and skipped. With no split under a sat this is
   * the old arithmetic exactly. */
  const pinned = new Set()
  if (live.length > 0 && totalSats >= live.length) {
    for (;;) {
      const rest = live.filter((l) => !pinned.has(l))
      const restWeight = totalWeight - [...pinned].reduce((a, l) => a + weightOf(l), 0)
      const pool = totalSats - pinned.size
      const under = rest.filter((l) => pool * weightOf(l) < restWeight)
      if (under.length === 0 || under.length === rest.length) break
      for (const l of under) pinned.add(l)
    }
  }
  for (const l of pinned) l.sats = 1
  const rest = legs.filter((l) => !pinned.has(l))
  const pool = totalSats - pinned.size
  const restWeight = totalWeight - [...pinned].reduce((a, l) => a + weightOf(l), 0)
  for (const l of rest) l.sats = restWeight > 0 ? Math.floor((pool * l.recipient.splitWeight) / restWeight) : 0
  let remainder = pool - rest.reduce((a, l) => a + l.sats, 0)
  const byWeight = [...rest].sort((a, b) => b.recipient.splitWeight - a.recipient.splitWeight)
  let i = 0
  while (remainder > 0 && byWeight.length) { byWeight[i % byWeight.length].sats += 1; remainder--; i++ }
  return legs
}

/** The smallest boost that can give each split a sat: the site's minimum, or
 *  the number of splits when a show has more of them than that. */
export function minBoostSats(recipients, siteMinimum) {
  const splits = (recipients || []).filter((r) => r?.splitWeight > 0).length
  return Math.max(siteMinimum, splits)
}


const KEYSEND_UNSUPPORTED_RE = /not_implemented|not implemented|unsupported|method not found/i

function friendlyError(msg) {
  const s = String(msg || '')
  if (KEYSEND_UNSUPPORTED_RE.test(s)) {
    // Mutiny named here until 2026-11-28; it shut down in 2024.
    return 'Your wallet can\'t pay node addresses (keysend). Your own node, or Alby Hub, can.'
  }
  if (/rejected|denied|declined/i.test(s)) return 'Payment declined in your wallet.'
  if (/insufficient|not enough|no funds|balance too low/i.test(s)) return 'Not enough balance in your wallet.'
  if (/expired/i.test(s)) return 'The invoice expired before it could be paid.'
  if (/no route|route not found|unable to find route/i.test(s)) return 'No payment route to this recipient.'
  return s.length > 140 ? s.slice(0, 140) + '…' : (s || 'Payment failed.')
}


function isCleanDecline(msg) {
  const s = String(msg || '')
  return isCleanPaymentDecline(s) || KEYSEND_UNSUPPORTED_RE.test(s)
}


function sendableLimit(meta, sats) {
  const min = typeof meta?.minSendable === 'number' ? meta.minSendable : null
  const max = typeof meta?.maxSendable === 'number' ? meta.maxSendable : null
  const msats = sats * 1000
  const fail = (kind, text) => Object.assign(new Error(text), { unpayable: kind })
  if (max !== null && (max <= 0 || (min !== null && max < min))) {
    return fail('closed', 'This recipient’s Lightning address is not accepting payments right now, so this split was not sent. That is on their side; your wallet was never asked to pay it.')
  }
  if (min !== null && msats < min) {
    return fail('min', `This recipient only takes payments of ${Math.ceil(min / 1000).toLocaleString('en-US')} sats or more, and this split came to ${sats.toLocaleString('en-US')}. Your wallet was never asked to pay it; a larger boost would reach them.`)
  }
  if (max !== null && msats > max) {
    return fail('max', `This recipient takes at most ${Math.floor(max / 1000).toLocaleString('en-US')} sats in one payment, and this split came to ${sats.toLocaleString('en-US')}. Your wallet was never asked to pay it.`)
  }
  return null
}


function legErrorDetail(e) {
  // A limit sentence is this file's own and is already in the donor's words;
  // friendlyError would clip it at 140 characters.
  if (e?.unpayable) return e.message
  return e?.lnurlReason
    ? `Their Lightning provider said: ${e.lnurlReason}`
    : friendlyError(e?.message || e)
}


export { friendlyError, isCleanDecline, sendableLimit, legErrorDetail }
