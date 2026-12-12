const NODE_PUBKEY = /^0[23][0-9a-f]{64}$/i

/**
 * Providers we deliberately pay over LNURL even though they publish a keysend
 * document.
 *
 * ⚠️ FOUNTAIN IS THE REASON THIS LIST EXISTS AND THE REASON IS NOT THAT IT
 * LACKS KEYSEND. It has keysend, it publishes the well-known, the payment
 * arrives and the sats land — it just never surfaces the TLV boostagram to the
 * person who received it. So the upgrade fires, does exactly what it was
 * designed to do, and the metadata is discarded at the far end. The LUD-21
 * comment is the only channel Fountain shows, and that is the channel route
 * two already fills.
 *
 * ⚠️ DO NOT "CORRECT" THIS BY TESTING WHETHER THE HOST SERVES THE WELL-KNOWN.
 * It does, and that is the trap. Nothing observable from our side separates a
 * provider that renders the TLV from one that drops it — the payment succeeds
 * identically either way. Membership here is knowledge about the provider,
 * never a probe.
 *
 * It is also 25 of the 111 measured legs, so this is the largest single
 * decision in the file.
 */
const LNURL_ONLY_DOMAINS = ['fountain.fm']

/**
 * Whether this address's domain is one we always pay over LNURL.
 *
 * ⚠️ EXACT-OR-PARENT, NEVER `endsWith`. A bare suffix test also matches
 * `notfountain.fm`, which would hand any third party the ability to strip the
 * inline boostagram off other people's payments by registering a hostname. The
 * value block is attacker-authored text, so the domain is lowercased and a
 * trailing root dot stripped first: `USER@Fountain.FM.` is the same host to
 * DNS.
 */
export function isLnurlOnlyAddress(address) {
  const domain = String(address || '').split('@')[1]?.trim().toLowerCase().replace(/\.$/, '')
  if (!domain) return false
  return LNURL_ONLY_DOMAINS.some((d) => domain === d || domain.endsWith(`.${d}`))
}

/**
 * The routing pair, taken from the documented `customData: [{...}]` shape or
 * from the top level, which some providers use instead.
 *
 * ⚠️ KEY AND VALUE ARE ONLY EVER TAKEN TOGETHER FROM THE SAME OBJECT. Pairing
 * a key from one source with a value from another misroutes the payment to
 * the wrong sub-account on a shared node, which is a stranger being paid.
 */
function firstCustomPair(data) {
  const entries = Array.isArray(data?.customData) ? data.customData : []
  for (const entry of [...entries, data]) {
    const k = entry?.customKey
    const v = entry?.customValue
    if (k == null || v == null) continue
    const customKey = String(k).trim()
    const customValue = String(v).trim()
    // The key is a TLV record number; a non-numeric one cannot go on the wire.
    if (!customKey || !customValue || !/^\d+$/.test(customKey)) continue
    return { customKey, customValue }
  }
  return {}
}

/**
 * A keysend document → a target, or null.
 *
 * `pubkey` is the documented field; `destination` and `nodeId` appear in the
 * wild. `tag: "keysend"` is deliberately not required — the strict pubkey
 * check is the real gate, and self-hosted endpoints are looser about the
 * envelope than the custodial ones.
 */
/**
 * The node pubkey a value block's `type: "node"` recipient names, or null.
 *
 * ⚠️ A NODE ADDRESS IN THE WILD IS NOT ALWAYS A BARE PUBKEY. Podcasters paste
 * their node's CONNECTION STRING — `<pubkey>@<host>:<port>`, the shape `lncli
 * connect` takes — into `<podcast:valueRecipient address>`, and Podcast Index
 * relays it as published. Handed to a wallet as the keysend destination it is
 * refused outright: Alby Hub answered `encoding/hex: invalid byte: '@'` on a
 * 2,200-sat leg to a `.onion:9735` address on 2026-09-04, three times, and the
 * show got nothing while its fee leg paid. The pubkey is the part before the
 * `@`; the host is how peers connect to the node and is not part of a payment.
 *
 * Same strict rule as parseKeysendResponse: 33-byte compressed secp256k1,
 * lowercased. Anything else — a lightning address that landed under the wrong
 * type, a truncated key, an empty string — is null, and the caller fails the
 * leg before asking a wallet to pay to it.
 */
export function nodePubkeyOf(address) {
  if (typeof address !== 'string') return null
  const head = address.trim().split('@')[0].trim()
  return NODE_PUBKEY.test(head) ? head.toLowerCase() : null
}

export function parseKeysendResponse(data) {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return null
  if (typeof data.status === 'string' && data.status.toUpperCase() === 'ERROR') return null
  const raw = data.pubkey ?? data.destination ?? data.nodeId
  const pubkey = typeof raw === 'string' ? raw.trim() : ''
  if (!NODE_PUBKEY.test(pubkey)) return null
  return { pubkey: pubkey.toLowerCase(), ...firstCustomPair(data) }
}

/**
 * Resolve `name@domain` to a keysend target, or null when the address does not
 * publish a usable one — which is the common case.
 *
 * @returns {Promise<KeysendTarget|null>}
 */
