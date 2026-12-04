import { grit } from '../domain'

// Cloud backup crypto. The recovery code is the only secret; three keys come out of it with HKDF-SHA256:
// the id names the backup on the server, the write key authorizes writes, the encrypt key seals the backup.
// The server never sees the code or the encrypt key.

export type CloudKeys = { backupId: string; writeKey: string; encKey: CryptoKey }

export class CloudDecryptError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'CloudDecryptError'
  }
}

const text = new TextEncoder()
const ascii = (s: string): Uint8Array<ArrayBuffer> => Uint8Array.from(text.encode(s))
const MAGIC = ascii('GRT1')
const SALT = ascii('grit-cloud-backup-v1')
const NONCE_BYTES = 12
const TAG_BYTES = 16

const toHex = (bytes: Uint8Array): string => Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')

const toBase64Url = (bytes: Uint8Array): string =>
  btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')

/** `code` is already normalized (the 25 characters). */
export async function deriveKeys(code: string): Promise<CloudKeys> {
  const ikm = await crypto.subtle.importKey('raw', ascii(code), 'HKDF', false, ['deriveBits'])
  const bits = async (info: string): Promise<Uint8Array<ArrayBuffer>> =>
    new Uint8Array(await crypto.subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: SALT, info: ascii(info) }, ikm, 256))
  const [id, write, encrypt] = [await bits('id'), await bits('write'), await bits('encrypt')]
  // Extractable so the test can compare the raw bytes with the shared vectors.
  const encKey = await crypto.subtle.importKey('raw', encrypt, 'AES-GCM', true, ['encrypt', 'decrypt'])
  return { backupId: toHex(id), writeKey: toBase64Url(write), encKey }
}

/** Envelope: `GRT1`, a 12-byte nonce, then the AES-GCM ciphertext with its tag. The nonce is random unless a test gives one. */
export async function seal(keys: CloudKeys, plaintext: string, nonce?: Uint8Array<ArrayBuffer>): Promise<Uint8Array> {
  const iv: Uint8Array<ArrayBuffer> = nonce ?? crypto.getRandomValues(new Uint8Array(NONCE_BYTES))
  const body = new Uint8Array(
    await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: MAGIC, tagLength: 128 }, keys.encKey, ascii(plaintext)),
  )
  const out = new Uint8Array(MAGIC.length + NONCE_BYTES + body.length)
  out.set(MAGIC, 0)
  out.set(iv, MAGIC.length)
  out.set(body, MAGIC.length + NONCE_BYTES)
  return out
}

export async function open(keys: CloudKeys, envelope: Uint8Array): Promise<string> {
  if (envelope.length < MAGIC.length + NONCE_BYTES + TAG_BYTES) throw new CloudDecryptError('The backup is too short.')
  if (!MAGIC.every((b, i) => envelope[i] === b)) throw new CloudDecryptError('This is not a Grit backup.')
  const iv = envelope.slice(MAGIC.length, MAGIC.length + NONCE_BYTES)
  const body = envelope.slice(MAGIC.length + NONCE_BYTES)
  try {
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv, additionalData: MAGIC, tagLength: 128 }, keys.encKey, body)
    return new TextDecoder().decode(plain)
  } catch {
    throw new CloudDecryptError('The backup could not be unlocked.')
  }
}

/** Lowercase hex SHA-256 of the UTF-8 text. */
export async function contentHash(value: string): Promise<string> {
  return toHex(new Uint8Array(await crypto.subtle.digest('SHA-256', ascii(value))))
}

export function newCode(): string {
  return grit.recoveryCodeFromRandom(new Int8Array(crypto.getRandomValues(new Uint8Array(25)).buffer))
}
