/** GET requests the Android app makes for the page (android/.../
 * NativeHttp.kt). With the screen off Android holds back a hidden page's
 * own network responses, while the bridge's events keep arriving - so what
 * must stay current in the background goes this way there. */

interface Pending {
  resolve: (result: NativeHttpResult) => void
  timer: ReturnType<typeof setTimeout>
}

export interface NativeHttpResult {
  /** 0 when the request never got an answer. */
  status: number
  body: string
}

// Generous: it only matters if the app never answers at all, and a hidden
// page's timers run late anyway.
const TIMEOUT_MS = 20_000

let nextId = 1
const pending = new Map<number, Pending>()

export function nativeHttpAvailable(): boolean {
  return typeof window !== 'undefined' && typeof window.BeaconAndroid?.httpGet === 'function'
}

export function nativeGet(url: string, headers: Record<string, string>): Promise<NativeHttpResult> {
  const id = nextId++
  const absolute = new URL(url, window.location.href).toString()
  return new Promise((resolve) => {
    const timer = setTimeout(() => {
      pending.delete(id)
      resolve({ status: 0, body: '' })
    }, TIMEOUT_MS)
    pending.set(id, { resolve, timer })
    window.BeaconAndroid!.httpGet!(id, absolute, JSON.stringify(headers))
  })
}

/** The app's `httpResult` event (see nativeAudioEngine.ts). */
export function settleNativeGet(id: unknown, status: unknown, body: unknown): void {
  if (typeof id !== 'number') return
  const request = pending.get(id)
  if (!request) return
  pending.delete(id)
  clearTimeout(request.timer)
  request.resolve({
    status: typeof status === 'number' ? status : 0,
    body: typeof body === 'string' ? body : '',
  })
}
