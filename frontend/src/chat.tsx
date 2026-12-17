import { memo, useEffect, useRef, useState } from 'react'
import Markdown from 'react-markdown'
import {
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
import { examples, modes, paidBlock, realTime, reason, routes, usd, type Ai, type Answer } from './ai'
import { label } from './ui'
import { useWorkspace } from './api'

const notice =
  '현재 무료 API 모드로 동작 중입니다. 가상 데이터 전용이며 실제 개인정보나 기밀을 입력하지 마세요.'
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
  code: '적용 요금제',
  cutoffHour: '전날 무료 취소 마감 시각',
  penaltyPct: '첫날 위약금 비율(%)',
  refundable: '환불 가능',
  metrics: '객실·매출',
  workload: '업무 현황',
  readyNow: '즉시 입실',
  rooms: '전체 객실',
  occupied: '점유 객실',
  occupancyRate: '점유율',
  revenue: '순매출',
  todayNetRevenueKrw: '오늘 순매출',
  monthNetRevenueKrw: '이번 달 순매출',
  totalGrossRevenueKrw: '누적 결제',
  totalRefundKrw: '누적 환불',
  totalNetRevenueKrw: '누적 순매출',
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
  product: '객실 상품',
  available: '가용',
  secured: '확보',
  priceKrw: '총액',
  from: '시작',
  to: '종료',
  averageOccupancy: '평균 점유율',
}
export function evidence(data: unknown, key = ''): React.ReactNode {
  if (key === 'readyRooms' && Array.isArray(data)) return data.length ? data.join(', ') + '호' : '없음'
  if (Array.isArray(data))
    return data.length
      ? data.map((v, i) => (
          <div className="ai-record" key={i}>
            {evidence(v)}
          </div>
        ))
      : '해당 내역이 없습니다.'
  if (data && typeof data === 'object')
    return (
      <div className="ai-fields">
        {Object.entries(data).map(([k, v]) => (
          <div key={k}>
            <b>{Object.hasOwn(fieldNames, k) ? fieldNames[k] : k}</b> {evidence(v, k)}
          </div>
        ))}
      </div>
    )
  if (typeof data === 'number') {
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
  const welcome = m.reason === 'GREETING' || m.reason === 'THANKS'
  const [source, pick] = useState('')
  const ref = v.sources.find((s) => s.id === source)
  return (
    <div className="ai-reply">
      <div className="ai-by">
        <Sparkles /> HotelFlow AI <span>{v.hotelName}</span>
        {!welcome && <small>{routes[m.apiType]}</small>}
      </div>
      <div className="ai-answer">
        <SafeText text={v.answer} />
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
              {evidence(ref.data)}
            </div>
          )}
        </details>
      )}
      {!welcome && (
        <div className="ai-meta" title={modes[m.mode] + ' · 실제 응답 ' + realTime(m.respondedAt)}>
          <span>
            <Clock3 /> 가상 {m.virtualAt.replace('T', ' ').slice(0, 16)}
          </span>
          <span>
            {m.apiType === 'FALLBACK'
              ? '모델 미사용 · ' + reason(m.reason)
              : m.model === 'standard'
                ? '이전 모델 정보 없음'
                : m.model}
          </span>
          <span>{m.latencyMs.toLocaleString()} ms</span>
          <span>
            추정 {usd(m.estimatedUsd)} ·{' '}
            {m.estimatedKrw.toLocaleString('ko-KR', { maximumFractionDigits: 4 })}원
          </span>
          {m.priorAttemptUsd > 0 && <span>이전 유료 시도 {usd(m.priorAttemptUsd)}</span>}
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
          <p>예시를 선택하거나 객실과 예약, 청소 현황을 직접 물어보세요.</p>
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
  const allowFree = s && !s.restrictions.FREE && s.effectiveRoute !== 'FALLBACK'
  const active = s?.effectiveRoute
  const explanation =
    blocked ||
    (s?.preference.mode === 'FALLBACK_SIMULATION'
      ? '폴백 체험'
      : reason(s?.restrictions[active === 'FREE' ? 'PAID' : 'FREE']))
  return (
    <div className="ai-compose">
      {ai.error && (
        <div role="alert" className="ai-warning">
          {ai.error} <button onClick={() => ai.reload()}>새로고침</button>
        </div>
      )}
      {ai.limited && (
        <div className="ai-warning">
          이 호텔의 질문 한도에 도달했습니다. 기존 대화는 계속 볼 수 있습니다.
        </div>
      )}
      {allowFree && (
        <label className="ai-disclosure">
          <input type="checkbox" checked={ai.ack} onChange={(e) => ai.confirmFree(e.target.checked)} />
          {ai.free
            ? full
              ? '위 무료 API 안내를 확인했습니다.'
              : notice + ' (확인)'
            : '무료 전환 허용 · 가상 데이터 전용이며 개인정보나 기밀을 입력하지 마세요.'}
        </label>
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
            value={ai.draft}
            maxLength={500}
            aria-label="AI 질문"
            onChange={(e) => ai.edit(e.target.value)}
            onKeyDown={(e) => {
              if (e.nativeEvent.isComposing && e.key === 'Enter') e.preventDefault()
            }}
            placeholder="호텔 운영에 대해 물어보세요"
            disabled={ai.busy || ai.limited}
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
          {s && (
            <>
              <select
                aria-label="AI 모드"
                title={blocked || '체험 모드'}
                disabled={ai.busy}
                value={s.preference.mode}
                onChange={(e) => ai.change({ mode: e.target.value as typeof s.preference.mode })}
              >
                {Object.entries(modes).map(([id, title]) => (
                  <option disabled={id === 'AUTO_PAID_FIRST' && !!blocked} key={id} value={id}>
                    {title}
                  </option>
                ))}
              </select>
              <select
                aria-label="AI 모델"
                disabled={ai.busy}
                value={s.preference.model}
                onChange={(e) => ai.change({ model: e.target.value })}
              >
                {s.allowedModels.map((m) => (
                  <option key={m}>{m}</option>
                ))}
              </select>
              <a href="#usage" className={'ai-path ' + active} title={explanation || 'AI API 현황'}>
                {active === 'FALLBACK' ? '폴백' : routes[s.effectiveRoute]}
                {blocked && ' · ' + blocked}
              </a>
            </>
          )}
        </div>
        <button
          type="submit"
          className="ai-send"
          aria-label="질문 보내기"
          disabled={ai.locked || !ai.draft.trim()}
          title={ai.free && !ai.ack ? '무료 API 안내를 확인해 주세요.' : '질문 보내기'}
        >
          {ai.busy ? <LoaderCircle className="ai-wait" /> : <ArrowUp />}
        </button>
      </form>
    </div>
  )
}
export function FloatingAi({ ai }: { ai: Ai }) {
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
            <a href="#chat">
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
export function AiChat({ ai }: { ai: Ai }) {
  return (
    <section className="ai-full">
      <div className="ai-top">
        <MessageSquareText /> 전체 대화 <b>{ai.turns.length}</b>
        <a href="#usage">
          AI API 현황 <ArrowUpRight />
        </a>
      </div>
      {ai.free && (
        <div className="ai-disclosure">
          <ShieldCheck />
          {notice}
        </div>
      )}
      <Thread ai={ai} full />
      <Composer ai={ai} full />
    </section>
  )
}
