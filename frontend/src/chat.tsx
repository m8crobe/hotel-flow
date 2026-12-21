import { memo, useEffect, useRef, useState } from 'react'
import Markdown from 'react-markdown'
import {
  ArrowLeft,
  ArrowUp,
  ArrowUpRight,
  ChevronDown,
  Clock3,
  History,
  Lightbulb,
  LoaderCircle,
  Maximize2,
  MessageSquareText,
  Paperclip,
  ShieldCheck,
  Sparkles,
  X,
} from 'lucide-react'
import { examples, modes, paidBlock, realTime, reason, replyBadge, routes, usd, type Ai, type Answer } from './ai'
import { label } from './ui'
import { useWorkspace } from './api'

function safeURL(url: string) {
  if (!/^https?:\/\//i.test(url)) return ''
  try {
    return new URL(url).href
  } catch {
    return ''
  }
}
function SafeText({ text }: { text: string }) {
  return (
    <Markdown
      skipHtml
      allowedElements={[
        'p',
        'strong',
        'em',
        'ul',
        'ol',
        'li',
        'blockquote',
        'pre',
        'code',
        'a',
        'br',
        'h3',
        'h4',
      ]}
      unwrapDisallowed
      urlTransform={safeURL}
      components={{
        a: ({ href, children }) =>
          href ? (
            <a href={href} target="_blank" rel="noopener noreferrer">
              {children}
            </a>
          ) : (
            <>{children}</>
          ),
      }}
    >
      {text}
    </Markdown>
  )
}

const fieldNames: Record<string, string> = {
  preparation: '오늘 15시 입실 위험',
  cause: '원인',
  expectedEnd: '청소 완료 예정',
  nextArrival: '다음 입실일',
  readyRooms: '즉시 입실 호실',
  code: '구분 코드',
  bookedAt: '예약 접수',
  matches: '전체 일치 건수',
  paidKrw: '총결제액',
  refundedKrw: '환불액',
  cancellationPenaltyKrw: '취소 예상 위약금',
  cancellationRefundKrw: '취소 예상 환불액',
  cutoffHour: '전날 무료 취소 마감 시각',
  penaltyPct: '첫날 위약금 비율(%)',
  refundable: '환불 가능',
  metrics: '객실·매출',
  bookingsByActor: '예약 주체별 현황',
  total: '총 예약',
  confirmed: '입실 전 확정',
  inHouse: '투숙 중인 예약',
  inHouseGuests: '투숙 인원',
  completed: '퇴실 완료',
  awaitingRoom: '호실 미배정',
  simState: '시뮬레이션 상태',
  simSpeed: '진행 배속',
  staff: '근무 직원',
  staffId: '직원 번호',
  role: '담당 업무',
  availableAt: '가용 시각',
  status: '상태',
  priority: '우선순위',
  queuedAt: '접수 시각',
  expectedStart: '예상 시작',
  minutes: '소요 시간(분)',
  kind: '거래 유형',
  transactions: '거래 건수',
  amountKrw: '거래액',
  provisional: '호실 미확정',
  roomTotalKrw: '숙박 요금',
  feesKrw: '추가 요금',
  extraBed: '엑스트라 베드',
  standardOccupancy: '기준 인원',
  maxOccupancy: '최대 인원',
  occupancy: '점유',
  cleaning: '청소',
  facility: '시설',
  sale: '판매',
  immediate: '즉시 입실 가능',
  workload: '업무 현황',
  readyNow: '즉시 입실',
  rooms: '전체 객실',
  occupied: '점유 객실',
  occupancyRate: '점유율',
  revenue: '객실 매출',
  periodNetReceiptsKrw: '기간 순수납액',
  totalNetReceiptsKrw: '누적 순수납액',
  totalFeesKrw: '누적 위약금·부가요금',
  periodFeesKrw: '기간 위약금·부가요금',
  todayBookedKrw: '오늘 미마감 예약액',
  bookedKrw: '미마감 예약액',
  bookedRooms: '미마감 객실 수',
  soldNights: '판매 객실 박수',
  adrKrw: '평균 객실 단가',
  todayNetRevenueKrw: '오늘 객실 매출',
  monthNetRevenueKrw: '이번 달 객실 매출',
  totalGrossRevenueKrw: '누적 결제',
  totalRefundKrw: '누적 환불',
  totalNetRevenueKrw: '누적 객실 매출',
  metric: '조회 지표',
  coverage: '운영 기록 범위',
  detailFrom: '개별 내역 시작일',
  highest: '일 객실 매출 최고',
  lowest: '일 객실 매출 최저',
  date: '일자',
  selectedDate: '기준일',
  month: '월',
  monthly: '월별 통계',
  dailyComparison: '전날과 비교',
  periodComparison: '기간 비교',
  earlier: '이전 기간',
  later: '이후 기간',
  netChange: '객실 매출 증감',
  receiptChange: '순수납액 증감',
  day: '숙박일',
  grossChange: '총결제 증감',
  refundChange: '환불 증감',
  deltaKrw: '증감액',
  changePct: '증감률',
  combinedNetKrw: '두 기간 객실 매출 합계',
  averageDailyNetKrw: '일평균 객실 매출',
  earlierSharePct: '이전 기간 객실 매출 비중',
  laterSharePct: '이후 기간 객실 매출 비중',
  revenueSharePct: '기간 내 객실 매출 비중',
  periodGrossRevenueKrw: '기간 결제',
  periodRefundKrw: '기간 환불',
  reservations: '예약',
  cancelled: '취소',
  cancellationRate: '취소율',
  arrivalsToday: '오늘 입실 예정',
  departuresToday: '오늘 퇴실 예정',
  checkedInToday: '오늘 입실',
  checkedOutToday: '오늘 퇴실',
  noShows: '노쇼',
  overdue: '퇴실 지연',
  waiting: '청소 대기',
  inProgress: '청소 진행',
  stopped: '판매 중지',
  averageCleaningWaitMinutes: '평균 대기(분)',
  averageWaitMinutes: '평균 대기(분)',
  availableStaff: '가용 직원',
  delayedRooms: '지연 위험 객실',
  virtualAt: '가상 시각',
  actorType: '주체',
  eventType: '업무',
  result: '결과',
  room: '호실',
  dueAt: '퇴실 예정',
  readyDelayed: '준비 지연',
  product: '상품 코드',
  name: '객실 상품',
  arrival: '입실일',
  guestCount: '인원',
  nights: '숙박 일수',
  vacant: '공실',
  available: '가용',
  secured: '확보',
  priceKrw: '총액',
  from: '시작',
  to: '종료',
  averageOccupancy: '평균 점유율',
}
export function evidence(data: unknown, key = '', legacy = false): React.ReactNode {
  if (key === 'readyRooms' && Array.isArray(data)) return data.length ? data.join(', ') + '호' : '없음'
  if (Array.isArray(data))
    return data.length
      ? data.map((v, i) => (
          <div className="ai-record" key={i}>
            {evidence(v, '', legacy)}
          </div>
        ))
      : '해당 내역이 없습니다.'
  if (data && typeof data === 'object')
    return (
      <div className="ai-fields">
        {Object.entries(data).map(([k, v]) => (
          <div key={k}>
            <b>{Object.hasOwn(fieldNames, k)
              ? legacy ? fieldNames[k].replace('객실 매출', '순수납액') : fieldNames[k]
              : k}</b> {evidence(v, k, legacy)}
          </div>
        ))}
      </div>
    )
  if (typeof data === 'number') {
    if (key === 'changePct' || key.endsWith('SharePct')) return data.toFixed(1) + '%'
    if (['averageOccupancy', 'occupancyRate', 'cancellationRate'].includes(key))
      return (data * 100).toFixed(1) + '%'
    return (
      data.toLocaleString('ko-KR', { maximumFractionDigits: 1 }) +
      (key === 'revenue' || key.endsWith('Krw') ? '원' : '')
    )
  }
  if (typeof data === 'boolean') return data ? '예' : '아니요'
  return typeof data === 'string' ? label(data) : '—'
}
function InfoList({ items }: { items: string[] }) {
  return (
    <ul>
      {items.map((text, i) => (
        <li key={i}>
          <SafeText text={text} />
        </li>
      ))}
    </ul>
  )
}
export const Response = memo(function Response({ value: v }: { value: Answer }) {
  const m = v.metadata
  const hasAdvice = v.risks.length > 0 || v.recommendations.length > 0
  const hasSummary = !!v.summary?.trim() && v.summary.trim() !== v.answer.trim()
  const badge = replyBadge(m)
  const attempted = m.inputTokens > 0 || m.outputTokens > 0 || m.priorAttemptUsd > 0 || m.usageUncertain
  const basic = badge === '기본 안내' && !attempted
  const [source, pick] = useState('')
  const ref = v.sources.find((s) => s.id === source)
  // Retained conversations from before V14 used the same keys for payment-date totals.
  const legacy = !!ref && ['getOperationsSummary', 'getPeriodStatistics'].includes(ref.tool)
    && !!ref.data && typeof ref.data === 'object' && !('totalNetReceiptsKrw' in ref.data)
  return (
    <div className="ai-reply">
      <div className="ai-by">
        <Sparkles /> HotelFlow AI <span>{v.hotelName}</span>
        <small>{badge}</small>
      </div>
      <div className="ai-answer">
        {m.reason === 'HOTEL_NAME' || m.reason === 'BOOKING_DETAILS' ? (
          v.answer
        ) : (
          <SafeText text={v.answer} />
        )}
      </div>
      {(hasSummary || hasAdvice) && (
        <details className="ai-detail">
          <summary>
            상세 분석 보기 <ChevronDown />
          </summary>
          {hasSummary && (
            <>
              <b>핵심 요약</b>
              <SafeText text={v.summary} />
            </>
          )}
          {hasAdvice && (
            <div className="ai-advice">
              {v.risks.length > 0 && (
                <div>
                  <b>위험 요인</b>
                  <InfoList items={v.risks} />
                </div>
              )}
              {v.recommendations.length > 0 && (
                <div>
                  <b>추천 조치</b>
                  <InfoList items={v.recommendations} />
                </div>
              )}
            </div>
          )}
          {v.sources.length > 0 && (
            <div className="ai-sources">
              <b>참조 근거</b>
              {v.sources.map((s) => (
                <button
                  key={s.id}
                  type="button"
                  aria-expanded={source === s.id}
                  onClick={() => pick(source === s.id ? '' : s.id)}
                >
                  <Paperclip />
                  {s.section}
                </button>
              ))}
            </div>
          )}
          {ref && (
            <div className="ai-evidence">
              <strong>
                {ref.tool} · {ref.virtualAt.replace('T', ' ')}
              </strong>
              {evidence(ref.data, '', legacy)}
            </div>
          )}
        </details>
      )}
      {!basic && (
        <div className="ai-meta" title={modes[m.mode] + ' · 실제 응답 ' + realTime(m.respondedAt)}>
          <span>
            <Clock3 /> 가상 {m.virtualAt.replace('T', ' ').slice(0, 16)}
          </span>
          <span>
            {m.apiType === 'FALLBACK'
              ? (attempted ? '모델 호출 후 서버 응답 · ' : '') + reason(m.reason)
              : m.model === 'standard'
                ? '이전 모델 정보 없음'
                : m.model}
          </span>
          {m.providerModel && m.providerModel !== m.model && <span>Google 응답 버전 {m.providerModel}</span>}
          {m.switchReason && <span>{m.selectedModel} 선택 · 무료 전환 사유 {reason(m.switchReason)}</span>}
          <span>{m.latencyMs.toLocaleString()} ms</span>
          {m.priorAttemptUsd > 0 ? (
            <span>유료 시도 포함 추정 {usd(m.estimatedUsd + m.priorAttemptUsd)}</span>
          ) : (
            <span>
              추정 {usd(m.estimatedUsd)} ·{' '}
              {m.estimatedKrw.toLocaleString('ko-KR', { maximumFractionDigits: 4 })}원
            </span>
          )}
          {m.usageUncertain && <span>사용량 미확인</span>}
          {(m.inputTokens > 0 || m.outputTokens > 0) && (
            <span>
              토큰 입력 {m.inputTokens} / 출력 {m.outputTokens}
            </span>
          )}
        </div>
      )}
    </div>
  )
})
function Examples({ ai }: { ai: Ai }) {
  return (
    <div className="ai-questions">
      {examples.map((question, i) => (
        <button
          type="button"
          key={question}
          disabled={ai.locked}
          onClick={(e) => {
            e.currentTarget.closest<HTMLElement>('[popover]')?.hidePopover()
            void ai.send(question)
          }}
        >
          <span>0{i + 1}</span>
          {question}
          <ArrowUpRight />
        </button>
      ))}
    </div>
  )
}
function Thread({ ai, full = false }: { ai: Ai; full?: boolean }) {
  const scroll = useRef<HTMLDivElement>(null)
  const all = ai.expanded || full
  const { box } = useWorkspace()
  const rows = all ? ai.turns : ai.pending ? [] : ai.turns.slice(-1)
  useEffect(() => {
    const container = scroll.current
    if (container)
      container.scrollTop =
        container.lastElementChild instanceof HTMLElement ? container.lastElementChild.offsetTop - 10 : 0
  }, [ai.turns.length, ai.pending])
  return (
    <div className="ai-feed" role="log" aria-label="AI 대화" ref={scroll}>
      {full && !rows.length && !ai.pending && (
        <div className="ai-start">
          <div className="ai-mark">
            <Sparkles />
          </div>
          <h2>{box.hotelName} 운영을 분석해 드릴게요</h2>
          <p>예약, 직원 업무, 매출 등 지금 호텔에서 궁금한 점을 자유롭게 물어보세요.</p>
          <Examples ai={ai} />
        </div>
      )}
      {rows.map(({ question, response }) => (
        <article key={response.metadata.requestId}>
          <p className="ai-question">{question}</p>
          <Response value={response} />
        </article>
      ))}
      {ai.pending && (
        <article>
          <p className="ai-question">{ai.pending}</p>
          <div className="ai-by">
            <LoaderCircle className="ai-wait" />
            운영 데이터를 확인하고 있습니다…
          </div>
        </article>
      )}
    </div>
  )
}
function Composer({ ai, full = false }: { ai: Ai; full?: boolean }) {
  const s = ai.status
  const blocked = s ? paidBlock(s) : ''
  const mode = s?.preference.mode
  const rules = mode === 'FALLBACK_SIMULATION'
  const paid = mode === 'AUTO_PAID_FIRST'
  const models = s?.allowedModels.filter((m) => m.route === (paid ? 'PAID' : 'FREE')) ?? []
  const missingModel = s && !rules && !models.some((m) => m.model === s.preference.model)
  const disabledReason = paid ? blocked : s?.budget.stopped ? '운영자 일시 중단' : ''
  const compose = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const bar = compose.current
    const main = bar?.closest('main')
    if (!bar || !main || full) return
    const observer = new ResizeObserver(() =>
      main.style.setProperty('--dock-height', bar.offsetHeight + 'px'),
    )
    observer.observe(bar)
    return () => {
      observer.disconnect()
      main.style.removeProperty('--dock-height')
    }
  }, [full])
  return (
    <div className="ai-compose" ref={compose}>
      {ai.error && (
        <div role="alert" className="ai-warning">
          {ai.error} <button onClick={() => ai.reload()}>새로고침</button>
        </div>
      )}
      {ai.limited && (
        <div className="ai-warning">오늘의 AI 질문 한도에 도달했습니다. 호텔명과 현재 매출 등은 계속 조회할 수 있습니다.</div>
      )}
      {ai.selected && (
        <div className="ai-selection">
          <button type="button" onClick={ai.clearSelection} aria-label="AI 선택 해제">
            {ai.selected} 참고 <X size={14} />
          </button>
        </div>
      )}
      {ai.notice && (
        <div className="ai-disclosure" role="status">
          <ShieldCheck />
          <span>{ai.notice}</span>
        </div>
      )}
      {disabledReason && (
        <div className="modelReason">
          {disabledReason}
          {paid && ' · 유료 모델 선택 불가'}
        </div>
      )}
      <form
        className="ai-form"
        onSubmit={(e) => {
          e.preventDefault()
          void ai.send()
        }}
      >
        <div className="ai-entry">
          <button
            type="button"
            className="ai-star"
            aria-label={full ? 'AI API 현황' : '최근 대화 보기'}
            title={full ? 'AI API 현황' : '최근 대화 보기'}
            onClick={() => {
              if (full) location.hash = 'usage'
              else if (ai.turns.length || ai.pending) ai.show(!ai.open)
              else location.hash = 'chat'
            }}
          >
            <Sparkles />
          </button>
          <input
            ref={ai.input}
            value={ai.draft}
            maxLength={500}
            aria-label="AI 질문"
            onChange={(e) => ai.edit(e.target.value)}
            onKeyDown={(e) => {
              if (e.nativeEvent.isComposing && e.key === 'Enter') e.preventDefault()
            }}
            placeholder="지금 호텔에서 어떤 점이 궁금하세요?"
          />
          {ai.draft.length > 400 && <small>{ai.draft.length}/500</small>}
        </div>
        <div className="ai-options">
          <button type="button" popoverTarget="ai-examples" className="ai-example" aria-label="예시 질문">
            <Lightbulb />
            예시 질문
          </button>
          <div popover="auto" id="ai-examples">
            <h2>
              <Lightbulb />
              예시 질문
            </h2>
            <Examples ai={ai} />
          </div>
          <select
            aria-label="AI 모드"
            disabled={ai.busy || !s}
            value={mode ?? ''}
            onChange={(e) => ai.change({ mode: e.target.value as keyof typeof modes })}
          >
            {!s && <option value="">모드 조회 중</option>}
            {Object.entries(modes).map(([id, title]) => (
              <option key={id} value={id}>
                {title}
              </option>
            ))}
          </select>
          <select
            aria-label="AI 모델"
            title={disabledReason || (missingModel ? undefined : s?.preference.model)}
            disabled={ai.busy || !s || rules || !!disabledReason}
            value={rules || missingModel ? '' : (s?.preference.model ?? '')}
            onChange={(e) => ai.change({ model: e.target.value })}
          >
            {missingModel && (
              <option value="" disabled>
                {s.restrictions.PAID === 'MODEL_PRICE_LIMIT'
                  ? '단가 상한 초과 · 다시 선택'
                  : models.length ? '모델을 다시 선택해 주세요' : '사용 가능한 모델 없음'}
              </option>
            )}
            {!s || rules ? (
              <option value="">{rules ? '모델 미사용' : '모델 조회 중'}</option>
            ) : (
              models.map((m) => (
                <option key={m.model} value={m.model} disabled={!!disabledReason}>
                  {m.model} · {routes[m.route]} · {m.costLevel}
                </option>
              ))
            )}
          </select>
          {!full && (
            <button type="button" className="ai-fold" onClick={() => ai.collapse(true)}>
              접기 <ChevronDown />
            </button>
          )}
        </div>
        <button
          type="submit"
          className="ai-send"
          aria-label="질문 보내기"
          disabled={ai.locked || !ai.draft.trim()}
          title="질문 보내기"
        >
          {ai.busy ? <LoaderCircle className="ai-wait" /> : <ArrowUp />}
        </button>
      </form>
    </div>
  )
}
export function FloatingAi({ ai }: { ai: Ai }) {
  if (ai.collapsed)
    return (
      <button className="ai-launch" onClick={() => ai.collapse(false)} aria-expanded={false}>
        <Sparkles /> AI 질문
      </button>
    )
  return (
    <div
      className="ai-dock"
      onKeyDown={(e) => {
        if (e.key === 'Escape') ai.show(false)
      }}
    >
      {ai.open && (!!ai.turns.length || !!ai.pending) && (
        <div className="ai-glass">
          <div className="ai-tools">
            <button onClick={() => ai.expand(!ai.expanded)}>
              <History />
              {ai.expanded ? '최근 대화만 보기' : '이전 대화 펼치기'}
            </button>
            <a href="#chat" onClick={() => ai.show(false)}>
              <Maximize2 />
              전체 화면으로 보기
            </a>
            <button aria-label="답변 닫기" title="닫기" onClick={() => ai.show(false)}>
              <X />
            </button>
          </div>
          <Thread ai={ai} />
        </div>
      )}
      <Composer ai={ai} />
    </div>
  )
}
export function AiChat({ ai, previous }: { ai: Ai; previous: string }) {
  return (
    <section className="ai-full">
      <div className="ai-top">
        <a className="ai-back" href={previous}>
          <ArrowLeft /> 뒤로
        </a>
        <MessageSquareText /> AI 분석 챗봇 <b>{ai.turns.length}</b>
        <a href="#usage">
          AI API 현황 <ArrowUpRight />
        </a>
      </div>
      <Thread ai={ai} full />
      <Composer ai={ai} full />
    </section>
  )
}
