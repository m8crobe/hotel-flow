import { useState } from 'react'
import {
  ChevronLeft,
  ChevronRight,
  ArrowDownUp,
  TriangleAlert,
  Search,
  Clock3,
  UserRound,
} from 'lucide-react'
import {
  useFilter,
  useWorkspace,
  useData,
  type Room,
  type Slot,
  type Task,
  type Alert,
  type Staff,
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
  Facts,
  Grid,
  Filter,
  Find,
  RoomFacts,
  StayModal,
  TraceModal,
  TraceLink,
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
function useRooms(tab: string) {
  const { value, error } = useData<Room[]>('operations/rooms')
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
  return { value, data, error, controls }
}
function RoomDetail({ room, close }: { room: Room; close: () => void }) {
  const { day } = useWorkspace()
  const slots = useData<Slot[]>('operations/schedule?from=' + day + '&to=' + shift(day, 6))
  return (
    <Modal title="객실 상세" close={close}>
      <RoomFacts room={room} />
      <h3>7일간 배정</h3>
      {slots.value ? (
        slots.value.filter((s) => s.roomNo === room.roomNo).length ? (
          slots.value
            .filter((s) => s.roomNo === room.roomNo)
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
  const { value, data, error, controls } = useRooms('rooms')
  const [grid, view] = useState(false),
    [selected, open] = useState<number>()
  if (!value) return <Pending error={error} />
  const room = value.find((r) => r.roomNo === selected)
  return (
    <>
      <section className="grades">
        {grades.map((g) => {
          const list = value.filter((r) => r.grade === g)
          return (
            <div key={g}>
              {label(g)}
              <strong>
                {list.filter((r) => r.occupancyStatus === 'OCCUPIED').length} / {list.length}실 투숙
              </strong>
            </div>
          )
        })}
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
            onRow={(r) => open(r.roomNo)}
            columns={[
              ['객실', (r) => r.roomNo, (r) => r.roomNo + '호'],
              ['상품', (r) => r.product, (r) => label(r.product)],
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
                  <button key={r.roomNo} className="room" onClick={() => open(r.roomNo)}>
                    <b>{r.roomNo}호</b> {label(r.product)}
                    <div>
                      {axes.map((a) => (
                        <Badge key={a} code={r[a]} />
                      ))}
                    </div>
                  </button>
                ))}
            </div>
          ))
        )}
      </section>
      {room && <RoomDetail room={room} close={() => open(undefined)} />}
    </>
  )
}
const stateOf = (s: Slot) => (s.overdue ? 'OVERDUE' : s.status)
export function Calendar() {
  const { day } = useWorkspace()
  const [start, set] = useFilter('start'),
    [no, open] = useState(''),
    [reverse, sort] = useState(false)
  const { value, data, controls, error } = useRooms('calendar')
  const from = start || day
  const days = Array.from({ length: 7 }, (_, i) => shift(from, i))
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
                        right = Math.min(
                          7,
                          Math.max(tick(s.endsAt), s.overdue ? tick(day + 'T23:59:59') : 0),
                        )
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
                          onClick={() => open(s.reservationNo)}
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
function staffName(n: number | null) {
  return n === null ? '미배정' : n === 0 ? '프런트 01' : '하우스키핑 ' + String(n).padStart(2, '0')
}
export function Cleaning({ alerts }: { alerts: Alert[] }) {
  const { day } = useWorkspace()
  const active = useData<Task[]>('operations/cleaning'),
    done = useData<Task[]>('operations/cleaning/completed'),
    staff = useData<Staff[]>('operations/staff')
  const slots = useData<Slot[]>('operations/schedule?from=' + day + '&to=' + day)
  const [q, find] = useFilter('cleaning-query'),
    [status, filter] = useFilter('cleaning-status'),
    [taskId, open] = useState<number>(),
    [staffId, choose] = useState<number>()
  if (!active.value || !done.value || !staff.value || !slots.value)
    return <Pending error={active.error || done.error || staff.error || slots.error} />
  // A job may complete between the two responses. Prefer its final state.
  const completedIds = new Set(done.value.map((task) => task.taskId))
  const openTasks = active.value.filter((task) => !completedIds.has(task.taskId))
  const all = [...openTasks, ...done.value]
  const task = all.find((t) => t.taskId === taskId)
  const person = staff.value.find((s) => s.staffId === staffId)
  const risks = slots.value.filter(
    (s) =>
      s.status === 'CONFIRMED' &&
      s.startsAt.startsWith(day) &&
      (s.readyDelayed ||
        alerts.some(
          (a) =>
            a.roomNo === s.roomNo && ['OVERDUE', 'OUT_OF_ORDER', 'CLEANING_DELAYED'].includes(a.code),
        ) ||
        openTasks.some((t) => t.roomNo === s.roomNo && t.expectedEnd > day + 'T15:00:00')),
  )
  const job = (p: Staff) =>
    p.status === 'IDLE' ? '배정 가능' : p.role === 'FRONT' ? '도착 고객 접수' : p.roomNo + '호 청소'
  return (
    <>
      {risks.length > 0 && (
        <div className="warning">
          <TriangleAlert />
          15:00 입실 준비 지연 위험{' '}
          {risks.map((s) => (
            <a href={'#trace/' + s.reservationNo} key={s.reservationNo}>
              {s.roomNo}호
            </a>
          ))}
        </div>
      )}
      <section>
        <div className="sectionHead">
          <h2>가상 직원 현황</h2>
        </div>
        <div className="workers">
          {staff.value.map((p) => (
            <button key={p.staffId} onClick={() => choose(p.staffId)}>
              <strong>
                <UserRound />
                {staffName(p.staffId)}
                <Badge code={p.status} />
              </strong>
              {job(p)} · {p.status === 'IDLE' ? '현재 가용' : time(p.availableAt) + ' 완료 예정'}
            </button>
          ))}
        </div>
      </section>
      <section>
        <div className="sectionHead">
          <h2>청소 대기열</h2>
          <div className="row">
            <Filter
              all="전체 상태"
              value={status}
              change={filter}
              options={['WAITING', 'IN_PROGRESS', 'DONE']}
            />
            <Find value={q} onChange={find} placeholder="객실 · 예약번호" />
          </div>
        </div>
        <Grid
          rows={all.filter(
            (t) =>
              (!status || status === t.status) &&
              (t.roomNo + ' ' + t.reservationNo).includes(q.toUpperCase()),
          )}
          id={(t) => t.taskId}
          onRow={(t) => open(t.taskId)}
          columns={[
            ['객실', (t) => t.roomNo, (t) => <b>{t.roomNo}호</b>],
            ['상태', (t) => t.status, (t) => <Badge code={t.status} />],
            ['예약번호', (t) => t.reservationNo, (t) => t.reservationNo],
            ['담당 직원', (t) => t.staffId ?? -1, (t) => staffName(t.staffId)],
            ['소요', (t) => t.minutes, (t) => t.minutes + '분'],
            ['시작 시각', (t) => t.expectedStart, (t) => time(t.expectedStart)],
            ['완료 시각', (t) => t.expectedEnd, (t) => time(t.expectedEnd)],
          ]}
        />
        <p className="foot">
          대기·진행 작업은 예상 시각을 표시합니다. 완료 이력은 최근 100건까지 조회됩니다.
        </p>
      </section>
      {task && (
        <Modal title={task.roomNo + '호 청소 상세'} close={() => open(undefined)}>
          <Facts
            items={{
              상태: label(task.status),
              직원: staffName(task.staffId),
              등록: time(task.queuedAt),
              시작: time(task.expectedStart),
              완료: time(task.expectedEnd),
              예약번호: task.reservationNo,
            }}
          />
          <TraceLink no={task.reservationNo} />
        </Modal>
      )}
      {person && (
        <Modal title={staffName(person.staffId)} close={() => choose(undefined)}>
          <Facts
            items={{
              상태: label(person.status),
              '현재 업무': job(person),
              '가용 시각': time(person.availableAt),
            }}
          />
        </Modal>
      )}
    </>
  )
}
export function Process({ no }: { no: string }) {
  const { recent } = useWorkspace()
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
