// One-off generator for src/backup/__fixtures__/cloud-vectors.json, kept for the record.
// Uses node:crypto only, independent of src/cloud/crypto.ts, so the web test and the Android test
// each compare their own implementation against a third, separate one.
// Run from the repository root: node web/scripts/cloud-vectors.mjs
import { createCipheriv, createHash, hkdfSync } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const fixtures = join(dirname(fileURLToPath(import.meta.url)), '..', 'src', 'backup', '__fixtures__')
const code = '7KQ4M2XD9PA3HVEW8TN5RB6JC'
const nonce = Buffer.from('000102030405060708090a0b', 'hex')
const plaintext = readFileSync(join(fixtures, 'web-v8.json'), 'utf8')

const derive = (info) => Buffer.from(hkdfSync('sha256', Buffer.from(code, 'utf8'), Buffer.from('grit-cloud-backup-v1', 'utf8'), Buffer.from(info, 'utf8'), 32))
const id = derive('id')
const write = derive('write')
const encrypt = derive('encrypt')

const magic = Buffer.from('GRT1', 'ascii')
const cipher = createCipheriv('aes-256-gcm', encrypt, nonce, { authTagLength: 16 })
cipher.setAAD(magic)
const body = Buffer.concat([cipher.update(plaintext, 'utf8'), cipher.final(), cipher.getAuthTag()])
const envelope = Buffer.concat([magic, nonce, body])

const vectors = {
  code,
  backupId: id.toString('hex'),
  writeKey: write.toString('base64url'),
  encKeyHex: encrypt.toString('hex'),
  nonceHex: nonce.toString('hex'),
  plaintext,
  envelopeBase64: envelope.toString('base64'),
  contentHashHex: createHash('sha256').update(plaintext, 'utf8').digest('hex'),
}
writeFileSync(join(fixtures, 'cloud-vectors.json'), JSON.stringify(vectors, null, 2) + '\n')
