import { handleBackup } from '../_lib/backupServer.js'
import { prefix, vercelBlobStore } from '../_lib/store.js'

export async function POST(request: Request): Promise<Response> {
  return handleBackup('download', request, vercelBlobStore(), Date.now(), prefix())
}
