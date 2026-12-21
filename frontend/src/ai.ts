import { useEffect, useRef, useState } from 'react'
import { api, ApiError, useWorkspace } from './api'

export const modes = {
  AUTO_PAID_FIRST: '자동(유료 우선)',
  FREE_ONLY: '무료 API 체험',
  FALLBACK_SIMULATION: '예산 소진 폴백 체험',
}
export const routes = { PAID: '유료 API', FREE: '무료 API', FALLBACK: '규칙 기반 폴백' }
type Mode = keyof typeof modes
type Route = keyof typeof routes
type Preference = { mode: Mode; model: string }
export type Status = {
  preference: Preference
  pendingPaidModels: string[]
  pricesVerifiedAt: string | null
  allowedModels: {
    model: string
    route: 'PAID' | 'FREE'
    costLevel: string
    inputUsdPerMillionTokens: string
    outputUsdPerMillionTokens: string
  }[]
  effectiveModel: string
  freeNotice: string
  effectiveRoute: Route
  routingMode: 'PAID_FIRST' | 'FREE_FIRST' | 'PAID_ONLY'
  restrictions: Partial<Record<Route, string>>
  budgetStatus: string
  budget: {
    period: string
    spentUsd: number
    remainingCreditUsd: number
    thresholdUsd: number
    reservedUsd: number
    remainingBudgetUsd: number
    stopped: boolean
    currentMonth: boolean
  }
  sessionRequests: number
  sessionLimit: number
  todayUtc: {
    calls: number
    inputTokens: number
    outputTokens: number
    success: number
    throttled: number
    fallbacks: number
    usd: number
    krw: number
    p95Ms: number
  }
  recent: { route: Route; reason: string; createdAt: string }[]
  updatedAt: string
}
export type Answer = {
  hotelName: string
  answer: string
  summary: string
  risks: string[]
  recommendations: string[]
  sources: { id: string; tool: string; section: string; data: unknown; virtualAt: string }[]
  metadata: {
    requestId: string
    selectedModel?: string
    providerModel?: string
    switchReason?: string
    virtualAt: string
    respondedAt: string
    mode: Mode
    apiType: Route
    model: string
    latencyMs: number
    inputTokens: number
    outputTokens: number
    estimatedUsd: number
    estimatedKrw: number
    priorAttemptUsd: number
    usageUncertain: boolean
    reason: string
  }
}
type Turn = { question: string; response: Answer }
export const examples = [
  '현재 호텔 운영 상황을 요약해 줘.',
  '오늘 체크아웃 시간이 지났는데 아직 퇴실하지 않은 객실은?',
  '지금 현장 고객이 바로 입실할 수 있는 객실은?',
  '오늘 오후 3시까지 준비가 완료되지 않을 가능성이 있는 객실과 청소 지연 원인은?',
  '현재 객실 등급별 예약 가능 수량과 내일 수용 가능 여부를 알려줘.',
  '최근 일주일간 객실 점유율과 예약 취소율은?',
  '지금 호텔 운영에서 가장 주의해야 할 문제와 개선 방안은?',
  '내가 방금 만든 예약은 현재 어떤 업무 단계에 있어?',
]
const reasons: Record<string, string> = {
  FREE_FIRST: '서버 무료 우선 설정',
  BUDGET_LOCK: '유료 예산 잠금',
  KILL_SWITCH: '운영자 일시 중단',
  MODE: '모드 설정',
  MODEL_PRICE_LIMIT: '선택 모델 단가 상한 초과',
  UNAVAILABLE: '사용 가능한 모델 없음',
  COOLDOWN: '호출 재개 대기',
  BUDGET_INSUFFICIENT: '이번 요청의 최대 예상 비용이 남은 앱 예산을 초과함',
  FREE_NOTICE_REQUIRED: '무료 전송 안내 확인 필요',
  FREE_DATA_DENIED: '보호 정보 전송 제한',
  BOOKING_NOT_FOUND: '현재 호텔에 없는 예약',
  BOOKING_DETAILS: '가상 예약 정보 조회',
  FREE_NEEDS_CONTEXT: '무료 조회에 필요한 객실이나 운영 항목을 지정해 주세요',
  GREETING: '인사',
  THANKS: '감사 인사',
  HOTEL_AGE: '개업일 미등록',
  HOTEL_LOCATION: '주소 미등록',
  WHY_UNKNOWN: '호텔 정보 안내',
  WHY_NAME: '호텔명 안내',
  WHY_PRICE: '객실 요금 안내',
  REVENUE: '객실 매출 조회',
  NO_STATISTICS: '통계 보유 기간 밖',
  PERIOD_STATISTICS: '기간 통계 조회',
  REVENUE_REASON: '객실 매출 계산 기준',
  OCCUPANCY: '점유율 조회',
  OCCUPANCY_EXPLANATION: '점유율 설명',
  OCCUPANCY_CALCULATION: '점유율 계산 기준',
  VIRTUAL_TIME: '가상 시각 조회',
  FUTURE_REVENUE: '매출 집계 기준',
  ROOM_COUNT: '전체 객실 수 조회',
  VACANCY: '공실 조회',
  HTTP_429: '공급자 요청 한도 초과',
  PROVIDER_ERROR: '공급자 연결 오류',
  PROVIDER_DNS: 'AI 서비스 주소 확인 실패',
  PROVIDER_TLS: 'AI 서비스 보안 연결 실패',
  DAILY_LIMIT: '일일 한도 도달',
  INPUT_BLOCKED: '보호 정보 또는 변경 요청',
  OUT_OF_SCOPE: '호텔 운영 범위 외 질문',
  HOTEL_NAME: '현재 호텔 이름 조회',
  ROOM_QUOTE: '객실 요금 조회',
  ROOM_NEXT: '예약 가능일 조회',
  ROOM_STATUS: '객실 상태 조회',
  ROOM_CONDITIONS: '조회 조건 확인',
  FEEDBACK: '피드백 응답',
  PREVIOUS_ANSWER_REJECTED: '이전 응답 안내',
  NEEDS_CONTEXT: '질문 맥락 확인',
  UNSUPPORTED: '지원하지 않는 요청',
  AI_INPUT_LIMIT: '입력 한도 초과',
  AI_TOOL_REJECTED: '도구 요청 거부',
  AI_OUTPUT_REJECTED: '조회 근거 확인 필요',
  AI_OUTPUT_TRUNCATED: '모델 출력 한도 도달',
  AI_OUTPUT_UNSAFE: '보호 정보 또는 실행 지시 차단',
  AI_OUTPUT_FORMAT: '답변 본문 확인 불가',
  AI_EMPTY: '모델 응답 없음',
  AI_OUTPUT_BLOCKED: '제공사 응답 제한',
  AI_TOOL_LIMIT: '조회 횟수 한도 도달',
  AI_TOOL_REPEAT: '중복 조회를 중단하고 현재 자료로 응답',
  USAGE_MISSING: '사용량 미확인',
  AI_MODEL_DENIED: '허용되지 않은 모델',
  REVOKED: '전송 승인 취소',
  TOOL: '도구 조회',
  OK: '응답 완료',
}
export function replyBadge(m: Answer['metadata']) {
  if (m.apiType !== 'FALLBACK') return routes[m.apiType]
  switch (m.reason) {
    case 'HOTEL_NAME':
    case 'HOTEL_AGE':
    case 'HOTEL_LOCATION':
      return '호텔 정보'
    case 'REVENUE':
    case 'NO_STATISTICS':
    case 'PERIOD_STATISTICS':
    case 'REVENUE_REASON':
    case 'VACANCY':
    case 'OCCUPANCY':
    case 'OCCUPANCY_EXPLANATION':
    case 'OCCUPANCY_CALCULATION':
    case 'VIRTUAL_TIME':
    case 'ROOM_COUNT':
    case 'ROOM_QUOTE':
    case 'ROOM_NEXT':
    case 'ROOM_STATUS':
    case 'BOOKING_DETAILS':
    case 'BOOKING_NOT_FOUND':
      return '실시간 조회'
    case 'FUTURE_REVENUE':
    case 'GREETING':
    case 'THANKS':
    case 'FEEDBACK':
    case 'WHY_PRICE':
    case 'WHY_NAME':
    case 'WHY_UNKNOWN':
    case 'NEEDS_CONTEXT':
    case 'ROOM_CONDITIONS':
    case 'PREVIOUS_TRUNCATED':
    case 'PREVIOUS_INPUT_LIMIT':
    case 'PREVIOUS_REPEATED':
    case 'PREVIOUS_ANSWER_REJECTED':
    case 'OUT_OF_SCOPE':
    case 'INPUT_BLOCKED':
    case 'UNSUPPORTED':
      return '기본 안내'
    default:
      return routes.FALLBACK
  }
}
export function reason(code?: string) {
  return code ? (Object.hasOwn(reasons, code) ? reasons[code] : code) : ''
}
export function usd(n: number) {
  return '$' + n.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 6 })
}
export function realTime(s: string) {
  return new Date(s).toLocaleString('ko-KR', { hour12: false })
}
export function paidBlock(s: Status) {
  return s.budget.stopped
    ? '운영자 일시 중단'
    : s.budgetStatus === 'BLOCKED'
      ? s.budget.currentMonth
        ? '유료 예산 잠금'
        : '새 주기 확인 대기'
      : ''
}

// The input describes the next request. Each reply has its own route badge.
function inputNotice(status?: Status) {
  if (!status || status.budget.stopped || status.preference.mode === 'FALLBACK_SIMULATION') return ''
  if (status.effectiveRoute === 'PAID') return '개인정보나 기밀은 입력하지 마세요.'
  if (status.effectiveRoute === 'FALLBACK')
    return '현재 AI 모델을 사용할 수 없어 호텔 데이터 기본 조회만 가능합니다.'
  const switched = status.preference.mode === 'AUTO_PAID_FIRST' && status.routingMode === 'PAID_FIRST'
  return (switched ? '무료 API로 전환되었습니다. ' : '무료 API 사용 중입니다. ') + status.freeNotice
}

// The Layout belongs to one sandbox and survives menu changes. AI traffic is independent of DES ticks.
export function useAi(page: string) {
  const { token, expire, selection, selectForAi } = useWorkspace()
  const [status, setStatus] = useState<Status>()
  const [turns, setTurns] = useState<Turn[]>([])
  const [draft, edit] = useState('')
  const input = useRef<HTMLInputElement>(null)
  const [pending, setPending] = useState('')
  const [saving, setSaving] = useState(false)
  const [open, show] = useState(false)
  const [expanded, expand] = useState(false)
  const [error, fail] = useState('')
  const [syncError, syncFail] = useState('')
  const [collapsed, collapse] = useState(false)
  const version = useRef(0)
  const writing = useRef(false)
  const mounted = useRef(true)
  function handle(e: unknown, report: (s: string) => void) {
    if (!mounted.current) return
    if (e instanceof ApiError && e.expired) expire()
    else report(e instanceof ApiError ? e.message : '연결이 불안정합니다. 대화 이력을 새로고침해 주세요.')
  }
  async function reload() {
    if (writing.current) return
    const n = ++version.current
    try {
      const [s, h] = await Promise.all([
        api<Status>(token, 'ai/status'),
        api<Turn[]>(token, 'ai/chat/history'),
      ])
      if (n === version.current) {
        setStatus(s)
        setTurns(h)
        syncFail('')
      }
    } catch (e) {
      if (n === version.current) handle(e, syncFail)
    }
  }
  useEffect(() => {
    mounted.current = true
    const sync = () => {
      if (!document.hidden) void reload()
    }
    void reload()
    const timer = setInterval(sync, 30000)
    window.addEventListener('focus', sync)
    return () => {
      mounted.current = false
      version.current++
      clearInterval(timer)
      window.removeEventListener('focus', sync)
    }
  }, [token])
  useEffect(() => {
    if (page === 'chat') {
      show(false)
      expand(false)
    }
  }, [page])
  async function change(p: Partial<Preference>) {
    if (writing.current) return
    writing.current = true
    version.current++
    setSaving(true)
    fail('')
    try {
      setStatus(await api<Status>(token, 'sandboxes/current/ai-preference', 'PATCH', p))
    } catch (e) {
      handle(e, fail)
    } finally {
      writing.current = false
      setSaving(false)
    }
  }
  const busy = saving || !!pending
  const limited = !!status && status.sessionRequests >= status.sessionLimit
  const locked = !status || busy
  async function send(
    text = draft,
    comparison?: { scenario: string; reservationNo?: string; version: string },
  ) {
    const question = text.trim()
    if (writing.current || locked || !question || text.length > 500) return
    writing.current = true
    version.current++
    if (!comparison) {
      input.current?.focus({ preventScroll: true })
      edit('')
    }
    setPending(question)
    show(!comparison && page !== 'chat')
    fail('')
    try {
      const response = await api<Answer>(
        token,
        'ai/chat',
        'POST',
        {
          question,
          comparison,
          expectedPreference: status?.preference,
          screen: comparison ? undefined : { page, ...selection },
        },
        AbortSignal.timeout(95000),
      )
      setTurns((prev) => [...prev, { question, response }])
      return response
    } catch (e) {
      handle(e, fail)
      if (!comparison) edit((current) => current || question)
    } finally {
      writing.current = false
      setPending('')
      if (mounted.current) void reload()
    }
  }
  return {
    status,
    turns,
    draft,
    input,
    notice: inputNotice(status),
    selected:
      selection?.reservationNo ||
      (selection?.room ? selection.room + '호' : selection?.from && selection.from + ' ~ ' + selection.to),
    clearSelection: () => selectForAi(undefined),
    edit,
    busy,
    pending,
    open,
    show,
    expanded,
    expand,
    change,
    send,
    reload,
    error: error || syncError,
    collapsed,
    collapse,
    limited,
    locked,
  }
}
export type Ai = ReturnType<typeof useAi>
