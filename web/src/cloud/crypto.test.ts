import { describe, expect, it } from 'vitest'
import vectors from '../backup/__fixtures__/cloud-vectors.json'
import { CloudDecryptError, contentHash, deriveKeys, newCode, open, seal } from './crypto'

const hex = (b: Uint8Array) => Array.from(b, (x) => x.toString(16).padStart(2, '0')).join('')
const fromHex = (s: string) => Uint8Array.from(s.match(/../g) ?? [], (x) => parseInt(x, 16))
const toBase64 = (b: Uint8Array) => btoa(String.fromCharCode(...b))
const fromBase64 = (s: string) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0))

describe('cloud crypto', () => {
  it('deriveKeys_matchesVectors', async () => {
    const keys = await deriveKeys(vectors.code)
    expect(keys.backupId).toBe(vectors.backupId)
    expect(keys.writeKey).toBe(vectors.writeKey)
    expect(hex(new Uint8Array(await crypto.subtle.exportKey('raw', keys.encKey)))).toBe(vectors.encKeyHex)
  })

  it('seal_withFixedNonce_matchesVectors', async () => {
    const keys = await deriveKeys(vectors.code)
    const envelope = await seal(keys, vectors.plaintext, fromHex(vectors.nonceHex))
    expect(toBase64(envelope)).toBe(vectors.envelopeBase64)
  })

  it('open_vectorEnvelope_givesPlaintext', async () => {
    const keys = await deriveKeys(vectors.code)
    expect(await open(keys, fromBase64(vectors.envelopeBase64))).toBe(vectors.plaintext)
  })

  it('open_tamperedByte_throws', async () => {
    const keys = await deriveKeys(vectors.code)
    const envelope = fromBase64(vectors.envelopeBase64)
    envelope[envelope.length - 1] = (envelope[envelope.length - 1] ?? 0) ^ 1
    await expect(open(keys, envelope)).rejects.toBeInstanceOf(CloudDecryptError)
  })

  it('open_wrongMagic_throws', async () => {
    const keys = await deriveKeys(vectors.code)
    const envelope = fromBase64(vectors.envelopeBase64)
    envelope[3] = 0x32
    await expect(open(keys, envelope)).rejects.toBeInstanceOf(CloudDecryptError)
  })

  it('open_shortEnvelope_throws', async () => {
    const keys = await deriveKeys(vectors.code)
    await expect(open(keys, fromBase64(vectors.envelopeBase64).slice(0, 20))).rejects.toBeInstanceOf(CloudDecryptError)
  })

  it('open_wrongCode_throws', async () => {
    const other = await deriveKeys(await newCode())
    await expect(open(other, fromBase64(vectors.envelopeBase64))).rejects.toBeInstanceOf(CloudDecryptError)
  })

  it('seal_randomNonce_differsEachTime', async () => {
    const keys = await deriveKeys(vectors.code)
    const a = await seal(keys, 'same text')
    const b = await seal(keys, 'same text')
    expect(toBase64(a)).not.toBe(toBase64(b))
    expect(await open(keys, a)).toBe('same text')
  })

  it('contentHash_matchesVectors', async () => {
    expect(await contentHash(vectors.plaintext)).toBe(vectors.contentHashHex)
  })

  it('newCode_givesTwentyFiveCharacters', () => {
    expect(newCode()).toMatch(/^[0-9A-Z]{25}$/)
    expect(newCode()).not.toBe(newCode())
  })
})
