import { useEffect, useState } from 'react'
import { useData, useWorkspace, useFilter, time, shift, type Stay, type Trace, type Daily } from './api'
import {
  Badge,
  Filter,
  Find,
  Grid,
  type Column,
  Empty,
  StayModal,
  TraceModal,
  Modal,
  Facts,
  TraceLink,
  Pending,
  label,
  delta,
} from './ui'
import { money } from './guest'

type RecordStay = Stay & { walkIn: boolean; arrivedAt: string | null }
const actors = ['USER', 'VIRTUAL_GUEST', 'VIRTUAL_STAFF', 'SYSTEM']
function Actors({
  value,
  set,
  all = false,
}: {
  value: string
  set: (s: string) => void
  all?: boolean
}) {
  return (
    <div className="row actors">
      {['', ...actors.slice(0, all ? 4 : 2)].map((a) => (
        <button key={a} aria-pressed={value === a} onClick={() => set(a)}>
          <Badge code={a || 'SYSTEM'}>{a ? label(a) : '전체 주체'}</Badge>
        </button>
      ))}
    </div>
  )
}
export function Reservations() {
  const { day, selectForAi } = useWorkspace()
  const [view, filter] = useFilter('stayView'),
    [actor, set] = useFilter('stayActor'),
    [kind, choose] = useFilter('stayKind'),
    [q, find] = useFilter('stayQ')
  const [no, open] = useState(''),
    [page, go] = useState(0)
  const path =
    'operations/reservations?limit=200&offset=' +
    page * 200 +
    (actor ? '&actorType=' + actor : '') +
    (view === '미입실' ? '&status=CONFIRMED' : view ? '&view=' + view : '')
  const { value, error } = useData<RecordStay[]>(path)
  const rows = value?.filter(
    (r) =>
      (!kind || r.walkIn === (kind === '현장방문')) &&
      (view !== '미입실' || (!r.arrivedAt && r.arrivalDate <= day)) &&
      (r.reservationNo + ' ' + r.roomNo).includes(q.toUpperCase()),
  )
  return (
    <section>
      <div className="sectionHead">
        <Actors
          value={actor}
          set={(v) => {
            go(0)
            set(v)
          }}
        />
        <div className="row">
          <Filter
            all="전체 상태"
            options={['ARRIVAL', 'DEPARTURE', 'IN_HOUSE', '미입실', 'NO_SHOW', 'OVERDUE']}
            value={view}
            change={(v) => {
              go(0)
              filter(v)
            }}
          />
          <Filter all="전체 방식" options={['사전예약', '현장방문']} value={kind} change={choose} />
          <Find placeholder="예약번호 · 객실" value={q} onChange={find} />
        </div>
      </div>
      {!rows ? (
        <Pending error={error} />
      ) : (
        <Grid
          rows={rows}
          id={(r) => r.reservationNo}
          onRow={(r) => {
            selectForAi({ reservationNo: r.reservationNo })
            open(r.reservationNo)
          }}
          columns={[
            ['예약번호', (r) => r.reservationNo, (r) => <b>{r.reservationNo}</b>],
            ['방식', (r) => Number(r.walkIn), (r) => (r.walkIn ? '현장방문' : '사전예약')],
            ['주체', (r) => r.actorType, (r) => <Badge code={r.actorType} />],
            ['상태', (r) => r.status, (r) => <Badge code={r.overdue ? 'OVERDUE' : r.status} />],
            ['객실', (r) => r.roomNo, (r) => r.roomNo + '호' + (r.roomProvisional ? ' (임시)' : '')],
            ['입실일', (r) => r.arrivalDate, (r) => r.arrivalDate],
            ['퇴실 예정', (r) => r.dueAt, (r) => time(r.dueAt)],
            ['실제 입실', (r) => r.enteredAt ?? '', (r) => time(r.enteredAt)],
            ['실제 퇴실', (r) => r.exitedAt ?? '', (r) => time(r.exitedAt)],
          ]}
        />
      )}
      <div className="foot row">
        <button className="btn" disabled={!page} onClick={() => go(page - 1)}>
          이전
        </button>
        {page + 1}페이지
        <button className="btn" disabled={value?.length !== 200} onClick={() => go(page + 1)}>
          다음
        </button>
        방식·번호·정렬은 현재 페이지 기준 (최대 200건)
      </div>
      {no && <StayModal no={no} close={() => open('')} />}
    </section>
  )
}
type Payment = { paidAt: string; kind: string; reservationNo: string; amount: number }
export function Payments() {
  const { selectForAi } = useWorkspace()
  const ledger = useData<Payment[]>('operations/ledger'),
    fees = useData<Payment[]>('operations/penalties')
  const [entry, open] = useState<Payment>(),
    [q, find] = useFilter('payQ'),
    [kind, select] = useFilter('payKind')
  if (!ledger.value || !fees.value) return <Pending error={ledger.error || fees.error} />
  const all = [...ledger.value, ...fees.value]
    .map((p, i) => ({ ...p, i }))
    .filter((p) => p.reservationNo.includes(q.toUpperCase()))
    .sort((a, b) => b.paidAt.localeCompare(a.paidAt) || b.i - a.i)
  const types = ['PAYMENT', 'ADDITIONAL', 'REFUND', 'PENALTY']
  const sum = (k: string) => all.reduce((s, p) => s + (p.kind === k ? p.amount : 0), 0)
  return (
    <>
      <section className="grades">
        {types.map((k) => (
          <div key={k}>
            {label(k)}
            <strong>{money(sum(k))}</strong>
          </div>
        ))}
        <div>
          순수납액<strong>{money(sum('PAYMENT') + sum('ADDITIONAL') - sum('REFUND'))}</strong>
        </div>
      </section>
      <section>
        <div className="sectionHead">
          <h2>모의 거래 원장</h2>
          <div className="row">
            <Filter all="전체 거래" options={types} value={kind} change={select} />
            <Find placeholder="예약번호" value={q} onChange={find} />
          </div>
        </div>
        <p className="foot">
          예약번호 검색 기준 합계입니다. 순수납액은 결제에서 환불을 뺀 금액입니다. 위약금은 정산에 이미 포함되며, 객실 매출은 운영 통계에서 확인할 수 있습니다.
        </p>
        <Grid
          rows={all.filter((p) => !kind || p.kind === kind)}
          id={(p) => p.i}
          onRow={(p) => {
            selectForAi({ reservationNo: p.reservationNo })
            open(p)
          }}
          columns={[
            ['가상 시각', (p) => p.paidAt, (p) => p.paidAt.slice(0, 19).replace('T', ' ')],
            ['예약번호', (p) => p.reservationNo, (p) => p.reservationNo],
            ['거래', (p) => p.kind, (p) => <Badge code={p.kind} />],
            [
              '금액',
              (p) => p.amount,
              (p) => (
                <b>
                  {p.kind === 'REFUND' ? '−' : ''}
                  {money(p.amount)}
                </b>
              ),
            ],
          ]}
        />
        {entry && (
          <Modal title={label(entry.kind)} close={() => open(undefined)}>
            <Facts
              items={{
                예약번호: entry.reservationNo,
                금액: money(entry.amount),
                시각: time(entry.paidAt),
              }}
            />
            <TraceLink no={entry.reservationNo} />
          </Modal>
        )}
      </section>
    </>
  )
}
type Period = Daily & {
  feeRevenue: number
  netReceipts: number
  soldNights: number
  adrKrw: number | null
  revParKrw: number
  historicalDays: number
  period: string
  endDate: string
  cancellationRate: number
  cancelled: number
  payments: number
  refunds: number
  noShows: number
}
const pct = (v: number) => Number((v * 100).toFixed(1)) + '%'
const count = (v: number) => v.toLocaleString('ko-KR') + '건'
const units = [
  ['DAILY', '일별'],
  ['MONTHLY', '월별'],
  ['QUARTERLY', '분기별'],
  ['YEARLY', '연도별'],
] as const
const indicators = [
  ['occupancyRate', '평균 점유율', pct],
  ['revenue', '객실 매출', money],
  ['feeRevenue', '위약금·부가요금', money],
  ['payments', '총 결제액', money],
  ['refunds', '환불액', money],
  ['netReceipts', '순수납액', money],
  ['reservations', '예약', count],
  ['cancelled', '취소', count],
  ['cancellationRate', '취소율', pct],
  ['noShows', '노쇼', count],
] as const

function PeriodChart({
  rows,
  initial,
  open,
}: {
  rows: Period[]
  initial: number
  open: (row: Period) => void
}) {
  const [index, setIndex] = useState(initial)
  const [key, title, format] = indicators[index]
  const max = Math.max(0.01, ...rows.map((d) => Math.abs(d[key])))
  const negative = rows.some((d) => d[key] < 0)
  const zero = negative ? '50%' : '0%'
  const latest = rows[rows.length - 1]
  const single = rows.length === 1
  return (
    <div>
      <div className="chartHead">
        <select
          aria-label={title + ' 차트 지표'}
          value={index}
          onChange={(e) => setIndex(Number(e.target.value))}
        >
          {indicators.map(([, name], i) => (
            <option key={name} value={i}>
              {name}
            </option>
          ))}
        </select>
        <small>{latest.period}</small>
      </div>
      <strong>
        {format(latest[key])}
        {key === 'revenue' && <small className="openDay">오늘 마감 전</small>}
      </strong>
      <div className="bars">
        <span className="baseline" style={{ bottom: zero }} />
        {rows.map((d) => (
          <button
            key={d.period}
            onClick={() => open(d)}
            title={d.period + ' · ' + title + ' ' + format(d[key])}
          >
            <i
              style={{
                height: Math.max(1, (Math.abs(d[key]) * (negative ? 52 : 104)) / max) + 'px',
                top: d[key] >= 0 ? 'auto' : '50%',
                bottom: d[key] >= 0 ? zero : 'auto',
              }}
            />
          </button>
        ))}
      </div>
      <div className={single ? 'ends single' : 'ends'}>
        {rows[0].period}
        {!single && <span>{latest.period}</span>}
      </div>
    </div>
  )
}

type Forecast = { day: string; bookedRooms: number; bookedKrw: number }

function BookingOutlook() {
  const { value, error } = useData<Forecast[]>('operations/forecast')
  return (
    <section className="stats">
      <div className="sectionHead"><h2>오늘부터 7일간 미마감 예약액</h2></div>
      <p className="range">숙박일별 예약과 투숙 중인 객실의 미마감 요금입니다. 취소·변경에 따라 달라질 수 있습니다.</p>
      {!value ? <Pending error={error} /> : (
        <ol className="outlook">
          {value.map((row, index) => (
            <li key={row.day}>
              <time dateTime={row.day}>{index === 0 ? '오늘' : row.day.slice(5).replace('-', '/')}</time>
              <span>{row.bookedRooms}실</span>
              <strong>{money(row.bookedKrw)}</strong>
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}

export function Stats() {
  const { day, selectForAi } = useWorkspace()
  const [unit, setUnit] = useState<(typeof units)[number][0]>('DAILY')
  const [dailyDays, setDaily] = useState(7)
  const [longDays, setLong] = useState(30)
  const [selected, open] = useState<string>()
  const daily = unit === 'DAILY'
  const days = daily ? dailyDays : longDays
  const from = shift(day, 1 - days)
  useEffect(() => {
    selectForAi({ from, to: day })
  }, [from, day, unit, selectForAi])
  function inspect(row: Period) {
    selectForAi({ from: row.date, to: row.endDate })
    open(row.period)
  }
  const { value, error } = useData<Period[]>(
    'operations/statistics?granularity=' + unit + '&from=' + from + '&to=' + day,
  )
  const detail = value?.find((row) => row.period === selected)
  return (
    <>
      <section className="stats">
        <div className="sectionHead">
          <div className="seg" role="group" aria-label="집계 단위">
            {units.map(([key, title]) => (
              <button key={key} aria-pressed={unit === key} onClick={() => setUnit(key)}>
                {title}
              </button>
            ))}
          </div>
          <div className="seg" role="group" aria-label="조회 기간">
            {(daily ? [7, 14, 30] : [30, 90, 180, 365]).map((n) => (
              <button
                key={n}
                aria-pressed={days === n}
                onClick={() => (daily ? setDaily(n) : setLong(n))}
              >
                최근 {n}일
              </button>
            ))}
          </div>
        </div>
        <p className="range">
          {from} ~ {day} · 객실 매출은 숙박일 기준입니다. 입실한 객실은 매일 자정에 전날 요금을 마감하며, 당일 퇴실은 즉시 반영합니다.
          {value?.some((row) => row.historicalDays > 0) &&
            ' 초기 가상 통계가 포함됩니다. 해당 기간은 일별 집계만 제공하며 개별 예약과 결제 내역은 없습니다.'}
        </p>
        {!value ? (
          <Pending error={error} />
        ) : !value.length ? (
          <Empty />
        ) : (
          <div className="graphs">
            {[0, 1, 8].map((i) => (
              <PeriodChart key={i} rows={value} initial={i} open={inspect} />
            ))}
          </div>
        )}
      </section>
      <BookingOutlook />
      {value && value.length > 0 && (
        <section className="statsTable">
          <div className="sectionHead">
            <h2>{units.find(([key]) => key === unit)?.[1]} 운영 지표</h2>
            <span>행을 선택하면 평균 객실 단가와 객실당 매출을 볼 수 있습니다.</span>
          </div>
          <Grid<Period>
            rows={value}
            id={(d) => d.period}
            onRow={inspect}
            columns={[
              ['기간', (d) => d.period, (d) => <b>{d.period}</b>],
              ...indicators.map(([key, title, format]): Column<Period> => [
                title,
                (d) => d[key],
                (d) => format(d[key]),
              ]),
            ]}
          />
        </section>
      )}
      {detail && (
        <Modal title={detail.period + ' 운영 지표'} close={() => open(undefined)}>
          <p>
            {detail.date} ~ {detail.endDate}
            {detail.endDate === day && ' · 오늘 마감 전'}
            {detail.historicalDays > 0 && ` · 초기 가상 통계 ${detail.historicalDays}일 포함`}
          </p>
          <Facts
            items={{
              ...Object.fromEntries(indicators.map(([key, title, format]) => [title, format(detail[key])])),
              '판매 객실 박수': detail.soldNights.toLocaleString('ko-KR') + '박',
              '평균 객실 단가 (ADR)': detail.adrKrw == null ? '—' : money(detail.adrKrw),
              '전체 객실당 매출 (RevPAR)': money(detail.revParKrw),
            }}
          />
          <p className="foot">
            객실 매출은 마감된 숙박료입니다. 위약금·부가요금과 선결제는 제외합니다.
            순수납액은 거래일 기준 결제에서 환불을 뺀 금액입니다. 예약·취소는 접수일, 노쇼는 확정일 기준입니다.
          </p>
        </Modal>
      )}
    </>
  )
}
export function Events() {
  const { recent, stream, selectForAi } = useWorkspace()
  const [actor, set] = useFilter('eventActor'),
    [q, find] = useFilter('eventQ'),
    [entry, open] = useState<Trace>()
  return (
    <section>
      <div className="sectionHead">
        <Actors value={actor} set={set} all />
        <Find value={q} onChange={find} placeholder="예약번호 · 업무" />
      </div>
      <p className="foot">{stream} · 최근 업무 60건</p>
      <Grid
        rows={recent.filter(
          (t) =>
            (!actor || t.actorType === actor) &&
            [t.reservationNo, t.eventType, label(t.eventType)].join(' ').includes(q.toUpperCase()),
        )}
        id={(t) => t.seq}
        onRow={(row) => {
          selectForAi({ reservationNo: row.reservationNo ?? undefined })
          open(row)
        }}
        columns={[
          ['순번', (t) => t.seq, (t) => t.seq],
          ['가상 시각', (t) => t.virtualAt, (t) => t.virtualAt.slice(0, 19).replace('T', ' ')],
          ['주체', (t) => t.actorType, (t) => <Badge code={t.actorType} />],
          ['예약번호', (t) => t.reservationNo ?? '', (t) => t.reservationNo ?? '—'],
          ['업무', (t) => t.eventType, (t) => label(t.eventType)],
          ['결과', (t) => t.result, (t) => <Badge code={t.result} />],
          ['변경', (t) => delta(t), (t) => <div className="truncate">{delta(t)}</div>],
        ]}
      />
      {entry && <TraceModal entry={entry} close={() => open(undefined)} />}
    </section>
  )
}
