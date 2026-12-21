import { Activity, ArrowUpRight, ChartNoAxesColumnIncreasing, Coins, MessageSquareText } from 'lucide-react'
import { type Ai, modes, paidBlock, realTime, reason, routes, usd } from './ai'
import { Pending } from './ui'

export function AiUsage({ ai }: { ai: Ai }) {
  const s = ai.status
  if (!s) return <Pending error={ai.error} />
  const { budget: b, todayUtc: t, effectiveRoute: r } = s
  const selected = s.allowedModels.find((m) => m.route === 'PAID' && m.model === s.preference.model)
  const lastModel = ai.turns
    .slice()
    .reverse()
    .find((turn) => turn.response.metadata.apiType !== 'FALLBACK')?.response.metadata.model
  const percent = b.thresholdUsd > 0 ? Math.min(100, (b.spentUsd * 100) / b.thresholdUsd) : 100
  const free = r === 'FREE' && s.preference.mode === 'AUTO_PAID_FIRST' && s.routingMode === 'PAID_FIRST'
  const availability = ai.limited
    ? '직접 조회 가능'
    : b.stopped
      ? '외부 호출 중단'
      : r === 'FALLBACK'
        ? '규칙 요약만 가능'
        : 'AI 사용 가능'
  return (
    <div className="ai-usage">
      <div className="ai-cards">
        <section>
          <div className="sectionHead">
            <h2>
              <Activity />
              현재 연결
            </h2>
            <span className={'ai-path ' + r}>{availability}</span>
          </div>
          <div className="ai-stat">
            <strong>{routes[r]}</strong>
            <span>{r === 'FALLBACK' ? '모델 미사용' : s.effectiveModel}</span>
          </div>
          <dl>
            <dt>체험 설정</dt>
            <dd>
              {modes[s.preference.mode]}
              {!s.pendingPaidModels?.includes(s.preference.model) && <> · {s.preference.model}</>}
            </dd>
            {selected && (
              <>
                <dt>선택 단가 · 100만 토큰</dt>
                <dd>입력 ${selected.inputUsdPerMillionTokens} / 출력 ${selected.outputUsdPerMillionTokens}</dd>
              </>
            )}
            {s.pricesVerifiedAt && (
              <>
                <dt>Google 단가 확인</dt>
                <dd>{realTime(s.pricesVerifiedAt)}</dd>
              </>
            )}
            <dt>최근 응답 모델</dt>
            <dd>{lastModel && lastModel !== 'standard' ? lastModel : '—'}</dd>
            <dt>무료 전환</dt>
            <dd>{free ? '자동 전환됨' : r === 'FREE' ? '무료 우선 사용 중' : '미전환'}</dd>
            <dt>유료 API</dt>
            <dd>{paidBlock(s) || reason(s.restrictions.PAID) || '사용 가능'}</dd>
            <dt>무료 API</dt>
            <dd>{reason(s.restrictions.FREE) || '사용 가능'}</dd>
          </dl>
        </section>
        <section>
          <div className="sectionHead">
            <h2>
              <Coins />
              월간 앱 추정 사용액
            </h2>
            <span>{b.period} UTC</span>
          </div>
          <div className="ai-stat">
            <strong>{usd(b.spentUsd)}</strong>
            <span> / {usd(b.thresholdUsd)} 전환 기준</span>
          </div>
          <div className="ai-meter">
            <div style={{ width: percent + '%' }} />
          </div>
          <dl>
            <dt>전환까지 남은 앱 예산</dt>
            <dd>{usd(b.remainingBudgetUsd)}</dd>
            <dt>진행 중인 요청에 확보한 금액</dt>
            <dd>{usd(b.reservedUsd)}</dd>
          </dl>
          <p>
            {!b.currentMonth && '이전 주기 · 운영자 확인 대기 중입니다. '}Google 실제 잔액은 이 화면에서 조회하지 않습니다.
            요청의 최대 예상 비용이 남은 앱 예산보다 크면 무료로 전환될 수 있습니다.
          </p>
        </section>
        <section>
          <div className="sectionHead">
            <h2>
              <ChartNoAxesColumnIncreasing />내 사용량
            </h2>
            <span>오늘 UTC</span>
          </div>
          <div className="ai-stat">
            <strong>{t.calls}회</strong>
            <span>외부 API 호출</span>
          </div>
          <dl>
            <dt>오늘 AI 질문</dt>
            <dd>
              {s.sessionRequests} / {s.sessionLimit}회
            </dd>
            <dt>입력 / 출력 토큰</dt>
            <dd>
              {t.inputTokens.toLocaleString()} / {t.outputTokens.toLocaleString()}
            </dd>
            <dt>폴백 / 한도 초과</dt>
            <dd>
              {t.fallbacks} / {t.throttled}회
            </dd>
            <dt>추정 비용</dt>
            <dd>
              {usd(t.usd)} · {t.krw.toLocaleString()}원
            </dd>
          </dl>
        </section>
      </div>
      <section>
        <div className="sectionHead">
          <h2>최근 호출·오류 및 전환 이력</h2>
          <a href="#chat">
            <MessageSquareText /> AI 분석 챗봇 <ArrowUpRight />
          </a>
        </div>
        <div className="ai-table">
          <table>
            <thead>
              <tr>
                <th>실제 시각</th>
                <th>API 경로</th>
                <th>결과</th>
                <th>처리 내역</th>
              </tr>
            </thead>
            <tbody>
              {s.recent.map((e, i) => (
                <tr key={i}>
                  <td>{realTime(e.createdAt)}</td>
                  <td>{routes[e.route]}</td>
                  <td>
                    <span
                      className={
                        'ai-path ' +
                        (e.route === 'FALLBACK'
                          ? 'FALLBACK'
                          : ['OK', 'TOOL'].includes(e.reason)
                            ? 'PAID'
                            : 'FREE')
                      }
                    >
                      {e.route === 'FALLBACK'
                        ? '규칙 응답'
                        : ['OK', 'TOOL'].includes(e.reason)
                          ? '성공'
                          : '전환·제한'}
                    </span>
                  </td>
                  <td>{reason(e.reason)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {!s.recent.length && <p className="ai-none">아직 호출 이력이 없습니다.</p>}
      </section>
      <p>현재 호텔의 최근 10건 · {realTime(s.updatedAt)} 기준 · 30초마다 갱신</p>
    </div>
  )
}
