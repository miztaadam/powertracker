import { runCleanup } from './_lib/cleanup.js'
import { prefix, vercelBlobStore } from './_lib/store.js'

/** The daily clean-up, called by Vercel Cron (`crons` in vercel.json) with `Authorization: Bearer <CRON_SECRET>`. */
export async function GET(request: Request): Promise<Response> {
  const secret = process.env.CRON_SECRET
  const headers = { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' }
  if (secret == null || secret === '' || request.headers.get('Authorization') !== `Bearer ${secret}`) {
    return new Response(JSON.stringify({ error: 'UNAUTHORIZED' }), { status: 401, headers })
  }
  try {
    const result = await runCleanup(vercelBlobStore(), Date.now(), prefix())
    return new Response(JSON.stringify(result), { status: 200, headers })
  } catch (e) {
    // A storage error's message can name a path, which holds a backup id: log only its kind.
    console.error(`backup clean-up failed: ${e instanceof Error ? e.name : 'unknown error'}`)
    return new Response(JSON.stringify({ error: 'SERVER_ERROR' }), { status: 500, headers })
  }
}
