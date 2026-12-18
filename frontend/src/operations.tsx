import { useEffect, useState } from 'react'
import { ChevronLeft, ChevronRight, ArrowDownUp, Search, Clock3 } from 'lucide-react'
import {
  useFilter,
  useWorkspace,
  useData,
  type Room,
  type Slot,
  type Trace,
  shift,
  time,
  dateText,
} from './api'
import {
  Badge,
  Empty,
  Pending,
  Modal,
  Grid,
  Filter,
  Find,
  RoomFacts,
  StayModal,
  TraceModal,
  label,
  tone,
  delta,
} from './ui'

const grades = ['STD', 'DLX', 'FAM', 'STE', 'PRE']
const axes = ['occupancyStatus', 'cleaningStatus', 'facilityStatus', 'saleStatus'] as const
const roomStates = [
  'OCCUPIED',
  'VACANT',
  'CLEAN',
  'CLEANING',
  'DIRTY',
  'NORMAL',
  'OUT_OF_ORDER',
  'OPEN',
  'STOPPED',
]
type Stock = { product: string; grade: string; vacant: number; unassignedHolds: number; readyNow: number }
const holdNote =
  '이 호실이 지정 배정된 것은 아니며, 동일 객실 상품의 기존 예약 수량 확보로 현장 판매가 제한됩니다.'
function saleState(room: Room, stock?: Stock) {
  if (room.assigned) return '호실 배정됨'
  if (room.immediate) return '즉시 입실 가능'
  if (
    stock &&
    !stock.readyNow &&
    stock.unassignedHolds > 0 &&
    room.occupancyStatus === 'VACANT' &&
    room.cleaningStatus === 'CLEAN' &&
    room.facilityStatus === 'NORMAL' &&
    room.saleStatus === 'OPEN'
  )
    return '상품 재고 확보 중'
  return ''
}
function SaleBadge({ state }: { state: string }) {
  if (!state) return null
  const held = state === '상품 재고 확보 중'
  return (
    <span
      className={'saleFlag ' + (held ? 'held' : state === '즉시 입실 가능' ? 'ready' : 'fixed')}
      title={held ? holdNote : undefined}
    >
      {state}
    </span>
  )
}
function useRooms(tab: string) {
  const board = useData<{ rooms: Room[]; products: Stock[] }>(tab === 'rooms' ? 'operations/room-board' : '')
  const calendar = useData<Room[]>(tab === 'calendar' ? 'operations/rooms' : '')
  const value = board.value?.rooms ?? calendar.value
  const error = board.error || calendar.error
  const stocks = board.value?.products ?? []
  const [q, search] = useFilter(tab + '-query'),
    [grade, select] = useFilter(tab + '-grade'),
    [status, filter] = useFilter(tab + '-status'),
    [floor, pick] = useFilter(tab + '-floor')
  const data =
    value?.filter(
      (r) =>
        (!grade || grade === r.grade) &&
        (!status || axes.some((a) => r[a] === status)) &&
        (!floor || floor === r.floor + '층') &&
        (r.roomNo + ' ' + label(r.product)).includes(q),
    ) ?? []
  const controls = (
    <div className="row">
      <Filter
        all="전체 층"
        value={floor}
        change={pick}
        options={[...new Set(value?.map((r) => r.floor + '층'))]}
      />
      <Filter value={grade} change={select} all="전체 등급" options={grades} />
      <Filter all="전체 상태" value={status} change={filter} options={roomStates} />
      <Find value={q} onChange={search} placeholder="객실 번호 · 상품" />
    </div>
  )
  return { value, data, error, controls, stocks }
}
function RoomDetail({ room, state, close }: { room: Room; state: string; close: () => void }) {
  const { day } = useWorkspace()
  const slots = useData<Slot[]>('operations/schedule?from=' + day + '&to=' + shift(day, 6))
  return (
    <Modal title="객실 상세" close={close}>
      <RoomFacts room={room} />
      <SaleBadge state={state} />
      {state === '상품 재고 확보 중' && <p>{holdNote}</p>}
      <h3>7일간 확정 배정</h3>
      {slots.value ? (
        slots.value.filter((s) => s.roomNo === room.roomNo && !s.roomProvisional).length ? (
          slots.value
            .filter((s) => s.roomNo === room.roomNo && !s.roomProvisional)
            .map((s) => (
              <a key={s.reservationNo} className="lineLink" href={'#trace/' + s.reservationNo}>
                {s.reservationNo} · {time(s.startsAt)} ~ {time(s.endsAt)} <ChevronRight />
              </a>
            ))
        ) : (
          <Empty />
        )
      ) : (
        <Pending error={slots.error} />
      )}
    </Modal>
  )
}
export function Rooms() {
  const { selectForAi } = useWorkspace()
  function inspect(room: number) {
    selectForAi({ room })
    open(room)
  }
  const { value, data, error, controls, stocks } = useRooms('rooms')
  const state = (r: Room) =>
    saleState(
      r,
      stocks.find((s) => s.product === r.product),
    )
  const [grid, view] = useState(false),
    [selected, open] = useState<number>()
  if (!value) return <Pending error={error} />
  const room = value.find((r) => r.roomNo === selected)
  return (
    <>
      <section className="stockSummary">
        <div className="sectionHead">
          <h2>상품별 가용 현황</h2>
          <small>현재부터 1박 · 기본 정원 기준</small>
        </div>
        <div className="stockGrid">
          {grades
            .flatMap((g) => stocks.filter((s) => s.grade === g))
            .map((s) => (
              <div key={s.product} className="stockItem">
                <strong>{label(s.product)}</strong>
                <dl>
                  <dt>물리 공실</dt>
                  <dd>{s.vacant}실</dd>
                  <dt>미배정 예약 확보</dt>
                  <dd>{s.unassignedHolds}건</dd>
                  <dt>즉시 판매 가능</dt>
                  <dd>{s.readyNow}실</dd>
                </dl>
              </div>
            ))}
        </div>
        <div className="grades">
          <strong>등급별 투숙</strong>
          {grades.map((g) => {
            const list = value.filter((r) => r.grade === g)
            return (
              <span key={g}>
                {label(g)}{' '}
                <b>
                  {list.filter((r) => r.occupancyStatus === 'OCCUPIED').length}/{list.length}실
                </b>
              </span>
            )
          })}
        </div>
      </section>
      <section>
        <div className="sectionHead">
          {controls}
          <div className="seg">
            <button aria-pressed={!grid} onClick={() => view(false)}>
              층별 맵
            </button>
            <button aria-pressed={grid} onClick={() => view(true)}>
              목록
            </button>
          </div>
        </div>
        {grid ? (
          <Grid
            rows={data}
            id={(r) => r.roomNo}
            onRow={(r) => inspect(r.roomNo)}
            columns={[
              ['객실', (r) => r.roomNo, (r) => r.roomNo + '호'],
              ['상품', (r) => r.product, (r) => label(r.product)],
              ['배정 · 판매 가능 여부', state, (r) => <SaleBadge state={state(r)} />],
              ...axes.map(
                (a, i) =>
                  [
                    ['점유', '청소', '시설', '판매'][i],
                    (r: Room) => r[a],
                    (r: Room) => <Badge code={r[a]} />,
                  ] as import('./ui').Column<Room>,
              ),
            ]}
          />
        ) : !data.length ? (
          <Empty />
        ) : (
          [...new Set(data.map((r) => r.floor))].map((f) => (
            <div className="floor" key={f}>
              <strong>{f}F</strong>
              {data
                .filter((r) => r.floor === f)
                .map((r) => (
                  <button key={r.roomNo} className="room" onClick={() => inspect(r.roomNo)}>
                    <b>{r.roomNo}호</b> {label(r.product)}
                    <div>
                      {axes.map((a) => (
                        <Badge key={a} code={r[a]} />
                      ))}
                    </div>
                    <SaleBadge state={state(r)} />
                  </button>
                ))}
            </div>
          ))
        )}
      </section>
      {room && <RoomDetail room={room} state={state(room)} close={() => open(undefined)} />}
    </>
  )
}
const stateOf = (s: Slot) => (s.overdue ? 'OVERDUE' : s.status)
export function Calendar() {
  const { day, selectForAi } = useWorkspace()
  const [start, set] = useFilter('start'),
    [no, open] = useState(''),
    [reverse, sort] = useState(false)
  const { value, data, controls, error } = useRooms('calendar')
  const from = start || day
  const days = Array.from({ length: 7 }, (_, i) => shift(from, i))
  useEffect(() => {
    selectForAi({ from, to: shift(from, 6) })
  }, [from, selectForAi])
  const schedule = useData<Slot[]>('operations/schedule?from=' + from + '&to=' + days[6])
  const list = reverse ? [...data].reverse() : data
  const tick = (s: string) => (Date.parse(s + 'Z') - Date.parse(from + 'T00:00Z')) / 86400000
  return (
    <section>
      <div className="sectionHead">
        {controls}
        <div className="row">
          <button className="btn" onClick={() => set('')}>
            오늘
          </button>
          <button
            className="btn"
            title="이전 주"
            disabled={from < '0001-01-08'}
            onClick={() => set(shift(from, -7))}
          >
            <ChevronLeft />
          </button>
          <input
            aria-label="시작일"
            type="date"
            min="0001-01-01"
            max="9999-12-25"
            value={from}
            onChange={(e) => {
              if (e.target.validity.valid) set(e.target.value)
            }}
          />
          <button
            className="btn"
            title="다음 주"
            disabled={from > '9999-12-18'}
            onClick={() => set(shift(from, 7))}
          >
            <ChevronRight />
          </button>
        </div>
      </div>
      <div className="row key">
        {['CONFIRMED', 'CHECKED_IN', 'OVERDUE', 'STOPPED'].map((s) => (
          <Badge key={s} code={s === 'STOPPED' ? 'IDLE' : s}>
            {label(s)}
          </Badge>
        ))}
        <span>배정 구간에 청소 여유 시간 포함</span>
      </div>
      {!schedule.value || !value ? (
        <Pending error={schedule.error || error} />
      ) : !list.length ? (
        <Empty />
      ) : (
        <div className="scroll">
          <div className="calendar">
            <div className="week">
              <button onClick={() => sort(!reverse)}>
                객실 <ArrowDownUp size={14} />
              </button>
              {days.map((d) => (
                <strong key={d} className={d === day ? 'today' : ''}>
                  {dateText(d)} ({'일월화수목금토'[new Date(d).getUTCDay()]})
                </strong>
              ))}
            </div>
            {list.map((r) => {
              const slots = schedule.value!.filter((s) => s.roomNo === r.roomNo)
              const stops = r.saleStatus === 'STOPPED'
              const late = slots.some((s) => s.overdue)
              return (
                <div className="lane" key={r.roomNo}>
                  <b>
                    {r.roomNo}호 <small>{label(r.product)}</small>
                  </b>
                  <div
                    style={{ height: late && slots.length > 1 ? 76 : 44 }}
                    className={stops ? 'stopped' : ''}
                  >
                    {stops && <span>판매 중지</span>}
                    {slots.map((s) => {
                      const left = Math.max(0, tick(s.startsAt)),
                        right = Math.min(7, Math.max(tick(s.endsAt), s.overdue ? tick(day + 'T23:59:59') : 0))
                      if (right <= left) return null
                      return (
                        <button
                          key={s.reservationNo}
                          className={tone(stateOf(s))}
                          style={{
                            left: (left / 7) * 100 + '%',
                            width: ((right - left) / 7) * 100 + '%',
                            top: late && !s.overdue ? 40 : 7,
                          }}
                          title={s.reservationNo + ' · ' + label(stateOf(s))}
                          onClick={() => {
                            selectForAi({ reservationNo: s.reservationNo })
                            open(s.reservationNo)
                          }}
                        >
                          {s.reservationNo} · {label(stateOf(s))}
                        </button>
                      )
                    })}
                  </div>
                </div>
              )
            })}
          </div>
        </div>
      )}
      {no && <StayModal no={no} close={() => open('')} />}
    </section>
  )
}
export function Process({ no }: { no: string }) {
  const { recent, selectForAi } = useWorkspace()
  useEffect(() => {
    if (/^R[0-9]{6,12}$/.test(no)) selectForAi({ reservationNo: no })
  }, [no, selectForAi])
  const suggestions = [...new Set(recent.map((e) => e.reservationNo).filter((n): n is string => !!n))]
  const [query, input] = useState(no),
    [actor, filter] = useState(''),
    [reverse, sort] = useState(false),
    [entry, open] = useState<Trace>()
  const trace = useData<Trace[]>(no ? 'reservations/' + no + '/trace' : '')
  const rows = trace.value?.filter((e) => !actor || e.actorType === actor) ?? []
  if (reverse) rows.reverse()
  return (
    <section>
      <div className="sectionHead">
        <form
          className="row"
          onSubmit={(e) => {
            e.preventDefault()
            const num = query.trim().toUpperCase().replace(/^R/, '')
            if (/^\d+$/.test(num)) location.hash = 'trace/R' + num.padStart(6, '0')
          }}
        >
          <input
            type="search"
            aria-label="예약번호"
            required
            pattern="[Rr]?[0-9]+"
            placeholder="예약번호 예) R000001"
            value={query}
            onChange={(e) => input(e.target.value)}
          />
          <button className="btn primary">
            <Search />
            조회
          </button>
        </form>
        <div className="row">
          <Filter
            all="전체 주체"
            options={['USER', 'VIRTUAL_GUEST', 'VIRTUAL_STAFF', 'SYSTEM']}
            value={actor}
            change={filter}
          />
          <button className="btn" onClick={() => sort(!reverse)}>
            <ArrowDownUp />
            {reverse ? '최신순' : '시간순'}
          </button>
        </div>
      </div>
      <div className="row key">
        최근 예약{' '}
        {suggestions.slice(0, 7).map((n) => (
          <a className={n === no ? 'current' : ''} href={'#trace/' + n} key={n}>
            {n}
          </a>
        ))}
      </div>
      {!no ? (
        <div className="empty">
          <Clock3 />
          예약번호를 조회하거나 최근 예약을 선택하세요.
        </div>
      ) : !trace.value ? (
        <Pending error={trace.error} />
      ) : !rows.length ? (
        <Empty />
      ) : (
        <div className="timeline">
          {rows.map((t) => (
            <button key={t.seq} onClick={() => open(t)}>
              <time>{t.virtualAt.slice(0, 19).replace('T', ' ')}</time>
              <Badge code={t.actorType}>
                {label(t.actorType)}
                <small>{t.actorType}</small>
              </Badge>
              <strong>{label(t.eventType)}</strong>
              <span>{delta(t)}</span>
              <Badge code={t.result} />
              <ChevronRight />
            </button>
          ))}
        </div>
      )}
      {entry && <TraceModal entry={entry} close={() => open(undefined)} link={false} />}
    </section>
  )
}
