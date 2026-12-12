import { isCleanPaymentDecline } from './utils.js'

export function distributeSats(totalSats, recipients, totalWeight) {
  const legs = recipients.map((r, index) => ({
    recipient: r,
    index,
    sats: Math.floor((totalSats * r.splitWeight) / totalWeight),
  }))
  let remainder = totalSats - legs.reduce((a, l) => a + l.sats, 0)
  const byWeight = [...legs].sort((a, b) => b.recipient.splitWeight - a.recipient.splitWeight)
  let i = 0
  while (remainder > 0 && byWeight.length) { byWeight[i % byWeight.length].sats += 1; remainder--; i++ }
  return legs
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
