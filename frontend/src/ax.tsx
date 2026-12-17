import { useEffect, useRef, useState } from 'react'
import { Clock3, MousePointerClick, Sparkles, RotateCcw, CheckCircle2 } from 'lucide-react'
import { api, useData, useWorkspace, type Stay } from './api'
import { routes, usd, type Ai, type Answer } from './ai'
import { Response, evidence } from './chat'
import './ax.css'

const scenarios = {
  A: ['15시 입실 준비', '오늘 15시까지 청소가 늦어질 객실과 원인을 확인하세요.'],
  B: ['무단 퇴실 지연', '퇴실 지연 객실과 후속 예약, 청소 대기열에 미치는 영향을 확인하세요.'],
  C: ['현장 방문 · 내일 수용', '2인 1박 기준으로 지금 입실 가능한 호실과 내일 만실 여부를 확인하세요.'],
  D: ['예약 추적 · 정책', '예약의 전체 처리 단계와 적용된 취소·노쇼 정책을 확인하세요.'],
}
type Scenario = keyof typeof scenarios
type Frame = {
  seed: string
  virtualAt: string
  version: string
  question: string
  sources: Answer['sources']
}
type Manual = { elapsed: number; clicks: number; moves: number }
type RecordPair = {
  frame: Frame
  manual?: Manual
  answer?: Answer
  responseMs?: number
  verdict?: string
}
const seconds = (ms: number) => (ms / 1000).toFixed(3) + '초'
const before = '측정 전'

function Timer({ start }: { start: number }) {
  const [now, tick] = useState(performance.now())
  useEffect(() => {
    const id = window.setInterval(() => tick(performance.now()), 100)
    return () => clearInterval(id)
  }, [])
  return (
    <strong>
      <Clock3 /> {((now - start) / 1000).toFixed(1)}초
    </strong>
  )
}

export function AxPanel({ page, ai }: { page: string; ai: Ai }) {
  const { box, busy, command, token, tell } = useWorkspace()
  const [scenario, choose] = useState<Scenario>('A')
  const [reservation, setReservation] = useState<string>()
  const [records, setRecords] = useState<Record<string, RecordPair>>({})
  const [reading, read] = useState('')
  const [working, setWorking] = useState(false)
  const [error, report] = useState('')
  const [timer, start] = useState<number | null>(null)
  const [counts, count] = useState({ clicks: 0, moves: 0 })
  const lock = useRef(false)
  const active = page === 'ax'
  const running = timer !== null
  const options = useData<Stay[]>(active && scenario === 'D' ? 'operations/reservations?limit=200' : '')
  const no = scenario === 'D' ? (reservation ?? options.value?.[0]?.reservationNo) : undefined
  const key = scenario + (no || '')
  const pair = records[key]
  const frame = pair?.frame
  const meta = pair?.answer?.metadata
  const change = (updates: Partial<RecordPair>) =>
    setRecords((old) => ({ ...old, [key]: { ...old[key], ...updates } }))
  const path =
    'operations/comparison?scenario=' + scenario + (no ? '&reservationNo=' + encodeURIComponent(no) : '')
  const unavailable = scenario === 'D' && !/^R[0-9]{6,12}$/.test(no ?? '')
  const blocked = busy || working || unavailable
  const changed = !!frame && (box.simState !== 'PAUSED' || box.virtualNow !== frame.virtualAt)

  useEffect(() => {
    if (!running) return
    function click(e: MouseEvent) {
      if (!(e.target instanceof Element) || e.target.closest('[data-ax-control]')) return
      count((prev) => ({ ...prev, clicks: prev.clicks + 1 }))
    }
    function move(e: HashChangeEvent) {
      if (new URL(e.oldURL).hash.split('/')[0] !== new URL(e.newURL).hash.split('/')[0])
        count((prev) => ({ ...prev, moves: prev.moves + 1 }))
    }
    document.addEventListener('click', click, true)
    window.addEventListener('hashchange', move)
    return () => {
      document.removeEventListener('click', click, true)
      window.removeEventListener('hashchange', move)
    }
  }, [running])

  async function measure(action: 'manual' | 'finish' | 'ai') {
    if (lock.current || blocked) return
    if (no) setReservation(no)
    lock.current = true
    setWorking(true)
    report('')
    const end = performance.now()
    try {
      if (!frame && box.simState === 'RUNNING' && !(await command('pause'))) return
      const current = await api<Frame>(token, path)
      if (frame && frame.version !== current.version)
        throw Error('조회 기준이 달라졌습니다. 새 측정을 선택하세요.')
      if (!frame) change({ frame: current })
      if (action === 'manual') {
        read('')
        count({ clicks: 0, moves: 0 })
        start(performance.now())
      } else if (action === 'finish' && timer !== null) {
        change({ manual: { ...counts, elapsed: end - timer } })
        start(null)
        read('')
        location.hash = 'ax'
      } else if (action === 'ai') {
        const begin = performance.now()
        const answer = await ai.send(current.question, {
          scenario,
          reservationNo: no,
          version: current.version,
        })
        if (answer) {
          read('')
          change({ answer, responseMs: performance.now() - begin, verdict: undefined })
        }
      }
    } catch (e) {
      const message = e instanceof Error ? e.message : '측정에 실패했습니다.'
      report(message)
      if (!active) tell(message)
      start(null)
    } finally {
      lock.current = false
      setWorking(false)
    }
  }
  if (!active && !running) return null
  const selected = frame?.sources.find((source) => source.id === reading)
  const manualBar = running && (
    <div className="ax-watch">
      <Timer start={timer} />{' '}
      <span>
        메뉴 이동 {counts.moves}회 · 클릭 {counts.clicks}회
      </span>
      {!active && <a href="#ax">비교 자료 보기</a>}
      <button
        data-ax-control
        className="btn"
        onClick={() => {
          start(null)
          read('')
        }}
        disabled={working}
      >
        중단
      </button>
      <button
        data-ax-control
        className="btn primary"
        disabled={working || !counts.clicks}
        title={!counts.clicks ? '운영 메뉴나 아래 자료를 열어 주세요.' : ''}
        onClick={() => measure('finish')}
      >
        측정 완료
      </button>
    </div>
  )
  if (!active) return manualBar
  return (
    <div className="ax">
      <section>
        <div className="ax-tabs">
          {(Object.keys(scenarios) as Scenario[]).map((id) => (
            <button
              key={id}
              aria-pressed={scenario === id}
              disabled={running || working}
              onClick={() => {
                choose(id)
                report('')
                read('')
              }}
            >
              <b>{id}</b>
              {scenarios[id][0]}
            </button>
          ))}
        </div>
        <div className="ax-task">
          <h2>{scenarios[scenario][1]}</h2>
          {scenario === 'D' && (
            <>
              <input
                aria-label="비교 예약번호"
                list="ax-stays"
                placeholder="예약번호"
                maxLength={13}
                value={no ?? ''}
                disabled={running || working}
                onChange={(e) => {
                  read('')
                  setReservation(e.target.value.toUpperCase())
                  report('')
                }}
              />
              <datalist id="ax-stays">
                {options.value?.map((r) => (
                  <option key={r.reservationNo} value={r.reservationNo}>
                    {r.roomNo}호
                  </option>
                ))}
              </datalist>
              {unavailable && <span>{options.error || '예약번호를 입력하세요.'}</span>}
            </>
          )}
          <div className="ax-info">
            {frame ? (
              <span>
                기준 시각 {frame.virtualAt.replace('T', ' ').slice(0, 19)} · 시드 {frame.seed}
              </span>
            ) : (
              <span>
                첫 측정 시 시계를 일시정지합니다. 두 방식 모두 같은 시드와 시각의 자료를 사용합니다.
              </span>
            )}
            {frame && !running && (
              <button
                className="btn"
                disabled={working}
                onClick={() => {
                  setRecords((old) => {
                    const copy = { ...old }
                    delete copy[key]
                    return copy
                  })
                  report('')
                  read('')
                }}
              >
                <RotateCcw />새 측정
              </button>
            )}
            {box.simState === 'PAUSED' && !running && (
              <button className="btn" disabled={working || busy} onClick={() => command('play')}>
                시계 재생
              </button>
            )}
          </div>
          {(error || changed) && (
            <p role="alert">
              {error ||
                '시계가 변경되었습니다. 기록은 이전 기준이며 추가 비교는 새 측정으로 시작하세요.'}
            </p>
          )}
        </div>
      </section>
      {manualBar}
      <section>
        <div className="ax-methods">
          <div>
            <h2>
              <MousePointerClick />
              기존 방식
            </h2>
            <strong>{running ? '측정 중' : pair?.manual ? seconds(pair.manual.elapsed) : before}</strong>
            <p>
              {pair?.manual
                ? '메뉴 이동 ' + pair.manual.moves + '회 · 클릭 ' + pair.manual.clicks + '회'
                : '메뉴와 자료를 직접 확인한 뒤 측정 완료를 누르세요.'}
            </p>
            <button
              className="btn"
              disabled={blocked || running || changed}
              onClick={() => measure('manual')}
            >
              기존 방식 체험
            </button>
          </div>
          <div>
            <h2>
              <Sparkles />
              AI 질의 방식
            </h2>
            <strong>
              {pair?.responseMs != null
                ? seconds(pair.responseMs)
                : ai.pending && working
                  ? '응답 대기 중'
                  : before}
            </strong>
            <p>
              {meta
                ? routes[meta.apiType] + ' · ' + meta.model + ' · 서버 ' + meta.latencyMs + ' ms'
                : '질문 전송부터 답변 수신까지 자동으로 측정합니다.'}
            </p>
            {ai.collapsed && ai.freeNotice && <p className="ai-warning">{ai.freeNotice}</p>}
            <button
              className="btn primary"
              disabled={blocked || running || ai.locked || changed}
              onClick={() => measure('ai')}
            >
              AI 질의 방식 체험
            </button>
            {ai.limited && <small>세션 질문 한도에 도달했습니다.</small>}
          </div>
        </div>
        {meta && !running && (
          <div className="ax-info ax-stats">
            <span>
              입력 {meta.inputTokens.toLocaleString()} · 출력 {meta.outputTokens.toLocaleString()} 토큰
            </span>
            <span>
              추정 비용 {usd(meta.estimatedUsd + meta.priorAttemptUsd)}
              {meta.usageUncertain && ' · 일부 사용량 미확인'}
            </span>
            {pair.manual && (
              <b>
                기존 대비 {seconds(Math.abs(pair.manual.elapsed - pair.responseMs!))}
                {pair.manual.elapsed >= pair.responseMs! ? ' 단축' : ' 증가'}
              </b>
            )}
          </div>
        )}
      </section>
      {frame && (running || meta) && (
        <section className="ax-data">
          <h2>{running ? '운영 자료' : '정확도 확인'} </h2>
          <p>
            {running
              ? '아래 자료 또는 왼쪽 운영 메뉴를 열어 확인하세요.'
              : '같은 시점의 운영 자료와 답변을 대조한 뒤 평가하세요.'}
          </p>
          <div className="ax-info">
            {frame.sources.map((s) => (
              <button
                className="btn"
                key={s.id}
                aria-pressed={reading === s.id}
                onClick={() => {
                  read(reading === s.id ? '' : s.id)
                }}
              >
                {s.section}
              </button>
            ))}
          </div>
          {selected && <div className="ai-evidence">{evidence(selected.data)}</div>}
          {!running && pair.answer && (
            <>
              <div className="ax-question">{frame.question}</div>
              <Response key={meta?.requestId} value={pair.answer} />
              <div className="ax-info ax-verdict">
                <CheckCircle2 />
                사용자 평가 · {pair.verdict || '확인 전'}
                {['정확', '일부 일치', '불일치'].map((v) => (
                  <button
                    key={v}
                    className="btn"
                    aria-pressed={v === pair.verdict}
                    onClick={() => change({ verdict: v })}
                  >
                    {v}
                  </button>
                ))}
              </div>
            </>
          )}
        </section>
      )}
    </div>
  )
}
