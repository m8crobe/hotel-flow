import { useState } from 'react'
import {
  useData,
  useWorkspace,
  useFilter,
  time,
  shift,
  dateText,
  type Stay,
  type Trace,
  type Daily,
} from './api'
import {
  Badge,
  Filter,
  Find,
  Grid,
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
  const { day } = useWorkspace()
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
          onRow={(r) => open(r.reservationNo)}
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
          순매출<strong>{money(sum('PAYMENT') + sum('ADDITIONAL') - sum('REFUND'))}</strong>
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
          예약번호 검색 기준 합계입니다. 위약금은 정산에 포함된 금액으로 순매출에 다시 더하지 않습니다.
        </p>
        <Grid
          rows={all.filter((p) => !kind || p.kind === kind)}
          id={(p) => p.i}
          onRow={(p) => open(p)}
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
type Day = Daily & { cancellationRate: number; occupied: number; cancelled: number }
const pct = (v: number) => Number((v * 100).toFixed(1)) + '%'
export function Stats() {
  const { day } = useWorkspace()
  const [period, set] = useState(7),
    [detail, open] = useState<Day>()
  const { value, error } = useData<Day[]>(
    'operations/daily?from=' + shift(day, 1 - period) + '&to=' + day,
  )
  const series = [
    ['occupancyRate', '점유율'],
    ['revenue', '순매출'],
    ['cancellationRate', '취소율'],
  ] as const
  return (
    <>
      <section>
        <div className="sectionHead">
          <h2>일별 운영 지표</h2>
          <div className="seg">
            {[7, 14, 30].map((n) => (
              <button key={n} aria-pressed={period === n} onClick={() => set(n)}>
                최근 {n}일
              </button>
            ))}
          </div>
        </div>
        {!value ? (
          <Pending error={error} />
        ) : (
          <div className="graphs">
            {series.map(([k, title]) => {
              const max = Math.max(0.01, ...value.map((d) => Math.abs(d[k])))
              const negative = value.some((d) => d[k] < 0)
              const zero = negative ? '50%' : '0%'
              const format = k === 'revenue' ? money : pct
              return (
                <div key={k}>
                  <h3>
                    {title} · 오늘 {format(value.at(-1)![k])}
                  </h3>
                  <div className="bars">
                    <span className="baseline" style={{ bottom: zero }} />
                    {value.map((d) => (
                      <button key={d.date} onClick={() => open(d)} title={d.date + ' ' + format(d[k])}>
                        <i
                          style={{
                            height: Math.max(1, (Math.abs(d[k]) * (negative ? 60 : 120)) / max) + 'px',
                            top: d[k] >= 0 ? 'auto' : '50%',
                            bottom: d[k] >= 0 ? zero : 'auto',
                          }}
                        />
                      </button>
                    ))}
                  </div>
                  <div className="ends">
                    {dateText(value[0].date)}
                    <span>{dateText(day)}</span>
                  </div>
                </div>
              )
            })}
          </div>
        )}
      </section>
      {value && (
        <section>
          <Grid
            rows={value}
            id={(d) => d.date}
            onRow={open}
            columns={[
              ['영업일', (d) => d.date, (d) => d.date],
              ['점유율', (d) => d.occupancyRate, (d) => pct(d.occupancyRate)],
              ['순매출', (d) => d.revenue, (d) => money(d.revenue)],
              ['예약', (d) => d.reservations, (d) => d.reservations],
              ['취소율', (d) => d.cancellationRate, (d) => pct(d.cancellationRate)],
            ]}
          />
        </section>
      )}
      {detail && (
        <Modal title={detail.date} close={() => open(undefined)}>
          <Facts
            items={{
              점유: detail.occupied + '실',
              순매출: money(detail.revenue),
              예약: detail.reservations,
              취소: detail.cancelled,
              취소율: pct(detail.cancellationRate),
            }}
          />
        </Modal>
      )}
    </>
  )
}
export function Events() {
  const { recent, stream } = useWorkspace()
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
        onRow={open}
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
