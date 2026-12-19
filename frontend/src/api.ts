import { createContext, useContext, useEffect, useState, useRef, useCallback } from 'react'

export type Clock = { virtualNow: string; simState: 'RUNNING' | 'PAUSED'; simSpeed: number }
export type Box = Clock & { sandboxId: string; hotelName: string }
export type Session = { sandbox: Box; token: string }
export type Alert = { code: string; roomNo: number; reservationNo: string | null }
export type Summary = {
  virtualNow: string
  metrics: { rooms: number; occupied: number; occupancyRate: number }
  workload: Record<
    | 'arrivalsToday'
    | 'departuresToday'
    | 'checkedInToday'
    | 'checkedOutToday'
    | 'noShows'
    | 'overdue'
    | 'waiting'
    | 'inProgress'
    | 'stopped',
    number
  >
  alerts: Alert[]
}
export type Room = {
  roomNo: number
  floor: number
  grade: string
  product: string
  occupancyStatus: string
  cleaningStatus: string
  facilityStatus: string
  saleStatus: string
  delayed: boolean
  reserved: boolean
  assigned?: boolean
  immediate?: boolean
}
export type Slot = {
  roomNo: number
  reservationNo: string
  startsAt: string
  endsAt: string
  status: string
  overdue: boolean
  roomProvisional: boolean
  readyDelayed: boolean
}
export type Stay = Omit<Slot, 'startsAt' | 'endsAt'> & {
  actorType: string
  product: string
  arrivalDate: string
  dueAt: string
  guestCount: number
  enteredAt: string | null
  exitedAt: string | null
}
type Impact = { roomNo: number; reservationNo: string; action: string }
type Crisis = { sandbox: Box; affected: Impact[] }

function crisisNotice({ sandbox, affected }: Crisis) {
  const names: Record<string, string> = {
    CLEANING: '청소',
    READY_DELAYED: '입실 준비 지연',
    OVERDUE: '무단 지연',
    ALTERNATIVE_ROOM_REVIEW: '판매 중지 · 대체 객실 검토',
    CHECK_IN: '체크인',
    WALK_IN: '현장 방문',
    CONFIRMED: '예약 확정',
    NO_SHOW: '노쇼',
    CANCELLED: '취소',
  }
  const byAction = new Map<string, string[]>()
  for (const { action, roomNo, reservationNo } of affected) {
    const items = byAction.get(action) ?? []
    items.push(roomNo + '호 ' + reservationNo)
    byAction.set(action, items)
  }
  return [
    time(sandbox.virtualNow) +
      ' · ' +
      new Set(affected.map((r) => r.roomNo)).size +
      '개 객실 · 예약 ' +
      affected.length +
      '건',
    ...Array.from(
      byAction,
      ([key, items]) => (names[key] ?? key) + ' ' + items.length + '건  ' + items.join(', '),
    ),
  ].join('\n')
}
export type Trace = {
  seq: number
  reservationNo: string | null
  virtualAt: string
  actorType: string
  eventType: string
  result: string
  beforeData: Record<string, unknown>
  afterData: Record<string, unknown>
  correlationId: string
}
export type Daily = { date: string; occupancyRate: number; reservations: number; revenue: number }
export const shift = (day: string, n: number) =>
  new Date(Date.parse(day.slice(0, 10) + 'T00:00Z') + n * 86400000).toISOString().slice(0, 10)
export const dateText = (s: string) => s.slice(5, 10).replace('-', '.')
export const time = (s?: string | null) => (s ? dateText(s) + ' ' + s.slice(11, 16) : '—')
const apiRoot = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '') + '/api/'
const key = 'sandbox_token'
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code?: string,
  ) {
    super(message)
  }
  get expired() {
    return this.status === 401 && this.code === 'SANDBOX_INVALID_OR_EXPIRED'
  }
}
async function apiError(res: Response) {
  const body = await res.json().catch(() => null)
  return new ApiError(body?.message ?? '서버에 연결할 수 없습니다.', res.status, body?.code)
}
export async function api<T>(
  token: string,
  path: string,
  method = 'GET',
  body?: unknown,
  signal?: AbortSignal,
): Promise<T> {
  const headers = new Headers()
  if (token) headers.set('X-Sandbox-Token', token)
  if (method !== 'GET') headers.set('Idempotency-Key', crypto.randomUUID())
  if (body) headers.set('Content-Type', 'application/json')
  const res = await fetch(apiRoot + path, {
    method,
    headers,
    signal: signal ?? AbortSignal.timeout(60000),
    body: JSON.stringify(body),
  })
  if (!res.ok) throw await apiError(res)
  return res.json()
}
function save(session: Session) {
  localStorage.setItem(key, session.token)
  return session
}
async function start(): Promise<Session> {
  const token = localStorage.getItem(key)
  if (token && /^[A-Za-z0-9_-]+$/.test(token)) {
    try {
      const sandbox = await api<Box>(token, 'sandboxes/current')
      return { token, sandbox }
    } catch (e) {
      if (!(e instanceof ApiError && e.expired)) throw e
    }
  }
  return save(await api<Session>('', 'sandboxes', 'POST', {}))
}

export function useSession() {
  const [session, set] = useState<Session>()
  const [error, fail] = useState('')
  const pending = useRef(false)
  const load = useCallback(async () => {
    if (pending.current) return
    pending.current = true
    fail('')
    set(undefined)
    try {
      set(await (navigator.locks ? navigator.locks.request('hotel-session', start) : start()))
    } catch (e) {
      fail(e instanceof ApiError ? e.message : '호텔에 연결할 수 없습니다. 네트워크와 브라우저 저장소를 확인하세요.')
    } finally {
      pending.current = false
    }
  }, [])
  useEffect(() => {
    load()
    const sync = (e: StorageEvent) => {
      if (e.key === key) load()
    }
    window.addEventListener('storage', sync)
    return () => window.removeEventListener('storage', sync)
  }, [load])
  return { session, error, load, reset: (s: Session) => set(save(s)) }
}

function useStream(token: string, receive: (data: Clock | Trace) => void, expire: () => void) {
  const [state, set] = useState('연결 중')
  const handler = useRef(receive)
  handler.current = receive
  useEffect(() => {
    const controller = new AbortController()
    let timer = 0,
      delay = 1000,
      last = ''
    const connect = async () => {
      try {
        const response = await fetch(apiRoot + 'sandboxes/current/events/stream?recent=true', {
          headers: {
            'X-Sandbox-Token': token,
            Accept: 'text/event-stream',
            ...(last ? { 'Last-Event-ID': last } : {}),
          },
          signal: controller.signal,
        })
        if (controller.signal.aborted) return
        if (response.status === 401 && (await apiError(response)).expired) return expire()
        if (!response.ok || !response.body) throw Error()
        const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
        set('실시간 연결')
        delay = 1000
        let rest = ''
        try {
          while (true) {
            const { value, done } = await reader.read()
            if (done || controller.signal.aborted) break
            rest += value
            const parts = rest.split(/\r?\n\r?\n/)
            rest = parts.pop()!
            for (const frame of parts) {
              const lines = frame.split(/\r?\n/)
              const field = (k: string) =>
                lines
                  .find((l) => l.startsWith(k + ':'))
                  ?.slice(k.length + 1)
                  .trim()
              const payload = field('data')
              if (!payload) continue
              handler.current(JSON.parse(payload))
              last = field('id') || last
            }
          }
        } finally {
          await reader.cancel()
        }
      } catch {
        /* Reconnect with the last fully parsed domain event. */
      }
      if (!controller.signal.aborted) {
        set('재연결 중')
        timer = window.setTimeout(connect, delay)
        delay = Math.min(15000, delay * 2)
      }
    }
    connect()
    return () => {
      controller.abort()
      clearTimeout(timer)
    }
  }, [token, expire])
  return state
}

export type AiSelection = { room?: number; reservationNo?: string; from?: string; to?: string }

export function useHotel({ token, sandbox }: Session, expire: () => void, reset: (s: Session) => void) {
  const [selection, selectForAi] = useState<AiSelection>()
  const filters = useRef(new Map<string, string>())
  const [box, set] = useState(sandbox),
    [revision, update] = useState(0),
    [busy, lock] = useState(false),
    [notice, tell] = useState('')
  const [recent, events] = useState<Trace[]>([])
  const refresh = useCallback(() => update((i) => i + 1), [])
  const timer = useRef(0)
  const stream = useStream(
    token,
    (data) => {
      if ('virtualNow' in data) {
        set((prev) => (data.virtualNow < prev.virtualNow ? prev : { ...prev, ...data }))
      } else {
        events((old) => [data, ...old].slice(0, 60))
        if (!timer.current)
          timer.current = window.setTimeout(() => {
            refresh()
            timer.current = 0
          }, 180)
      }
    },
    expire,
  )
  useEffect(() => () => clearTimeout(timer.current), [])
  useEffect(() => {
    if (notice) {
      const t = setTimeout(() => tell(''), notice.includes('\n') ? 12000 : 5500)
      return () => clearTimeout(t)
    }
  }, [notice])
  const command = async (path: string, body?: unknown) => {
    if (busy) return false
    lock(true)
    try {
      if (path === 'reset') {
        reset(await api<Session>(token, 'sandboxes/current/reset', 'POST'))
        location.hash = 'overview'
      } else if (path.startsWith('presets/')) {
        const result = await api<Crisis>(token, 'simulation/' + path, 'POST')
        set(result.sandbox)
        tell(crisisNotice(result))
      } else {
        const box =
          path === 'rename'
            ? await api<Box>(token, 'sandboxes/current', 'PATCH', body)
            : await api<Box>(token, 'simulation/' + path, 'POST', body)
        set(box)
      }
      refresh()
      return true
    } catch (e) {
      if (e instanceof ApiError && e.expired) expire()
      else tell(e instanceof ApiError ? e.message : '연결을 확인한 뒤 현재 상태를 다시 조회하세요.')
      return false
    } finally {
      lock(false)
    }
  }
  return {
    filters,
    selection,
    selectForAi,
    box,
    stream,
    recent,
    day: box.virtualNow.slice(0, 10),
    token,
    revision,
    refresh,
    expire,
    command,
    busy,
    notice,
    tell,
  }
}
export const Hotel = createContext<ReturnType<typeof useHotel>>(null!)
export const useWorkspace = () => useContext(Hotel)

export function useData<T>(path: string) {
  const { revision, token, expire, day } = useWorkspace()
  const [result, put] = useState<{ path: string; value?: T; error?: string }>()
  useEffect(() => {
    if (!path) return
    const c = new AbortController()
    api<T>(token, path, 'GET', undefined, c.signal)
      .then((value) => {
        if (!c.signal.aborted) put({ path, value })
      })
      .catch((e) => {
        if (c.signal.aborted) return
        if (e instanceof ApiError && e.expired) expire()
        else put({ path, error: e instanceof ApiError ? e.message : '데이터 조회에 실패했습니다.' })
      })
    return () => c.abort()
  }, [path, token, revision, day, expire])
  return result?.path === path ? result : { path, value: undefined, error: undefined }
}

// Keep filters within this mounted sandbox without polling hidden screens.
export function useFilter(name: string) {
  const { filters } = useWorkspace()
  const [value, set] = useState(() => filters.current.get(name) ?? '')
  return [
    value,
    (v: string) => {
      filters.current.set(name, v)
      set(v)
    },
  ] as const
}
