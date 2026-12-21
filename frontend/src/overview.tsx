import { useEffect, useState } from 'react'
import {
  AlarmClock,
  Ban,
  BedDouble,
  Bell,
  BellRing,
  X,
  Brush,
  ChevronRight,
  LogIn,
  LogOut,
  UserRoundX,
} from 'lucide-react'
import {
  useFilter,
  useWorkspace,
  useData,
  type Summary,
  type Alert,
  type Room,
  type Trace,
  type Daily,
  shift,
  dateText,
} from './api'
import {
  Badge,
  Pending,
  Empty,
  Modal,
  Grid,
  Filter,
  Find,
  label,
  RoomFacts,
  TraceModal,
  TraceLink,
} from './ui'

const colors = ['#12b5a0', '#497bec', '#ffb04d', '#a1afc3']
function RoomChart({ rooms }: { rooms: Room[] }) {
  const counts = [0, 0, 0, 0]
  rooms.forEach(
    (r) =>
      counts[
        r.saleStatus === 'STOPPED'
          ? 3
          : r.occupancyStatus === 'OCCUPIED'
            ? 1
            : r.cleaningStatus !== 'CLEAN'
              ? 2
              : 0
      ]++,
  )
  let sum = 0
  return (
    <section className="distribution">
      <div className="sectionHead">
        <h2>객실 상태 분포</h2>
        <a href="#rooms">
          객실 현황
          <ChevronRight />
        </a>
      </div>
      <div className="donutRow">
        <div className="ring">
          <svg viewBox="0 0 120 120">
            {counts.map((n, i) => {
              const off = sum
              sum += n
              return (
                n > 0 && (
                  <circle
                    key={i}
                    cx="60"
                    cy="60"
                    r="50"
                    fill="none"
                    strokeWidth="15"
                    stroke={colors[i]}
                    pathLength={rooms.length}
                    strokeDasharray={
                      Math.max(0.1, n - (n === rooms.length ? 0 : 0.07)) + ' ' + rooms.length
                    }
                    strokeDashoffset={-off}
                    transform="rotate(-90 60 60)"
                  />
                )
              )
            })}
          </svg>
          <div>
            <span>전체 객실</span>
            <b>
              {rooms.length}
              <small>실</small>
            </b>
          </div>
        </div>
        <div className="legend">
          {['청소 완료 공실', '투숙 중', '청소 대기·진행', '판매 중지'].map((v, i) => (
            <div key={v}>
              <i style={{ background: colors[i] }} />
              {v}
              <strong>{counts[i]}실</strong>
              <span>{Math.round((counts[i] * 100) / rooms.length)}%</span>
            </div>
          ))}
        </div>
      </div>
    </section>
  )
}
function Trend() {
  const { day } = useWorkspace()
  const [days, set] = useState(7),
    [hover, point] = useState<number | null>(null)
  const { value: data, error } = useData<Daily[]>(
    'operations/daily?from=' + shift(day, 1 - days) + '&to=' + day,
  )
  const values = data?.map((d) => Math.round(d.occupancyRate * 100)) ?? []
  const max = Math.max(20, Math.ceil(Math.max(...values) / 20) * 20)
  const x = (i: number) => (i * 600) / (days - 1),
    y = (i: number) => 160 - (values[i] * 160) / max
  let line = 'M0 ' + y(0)
  for (let i = 1; i < values.length; i++) {
    const mid = (x(i - 1) + x(i)) / 2
    line += ' C' + mid + ' ' + y(i - 1) + ' ' + mid + ' ' + y(i) + ' ' + x(i) + ' ' + y(i)
  }
  return (
    <section className="trend">
      <div className="sectionHead">
        <h2>객실 점유율 추이</h2>
        <select aria-label="점유율 기간" value={days} onChange={(e) => set(Number(e.target.value))}>
          {[7, 14, 30].map((n) => (
            <option key={n} value={n}>
              최근 {n}일
            </option>
          ))}
        </select>
      </div>
      {!data ? (
        <Pending error={error} />
      ) : (
        <div
          className="plot"
          onPointerLeave={() => point(null)}
          onPointerMove={(e) => {
            const rect = e.currentTarget.getBoundingClientRect()
            point(Math.round(((e.clientX - rect.left) / rect.width) * (days - 1)))
          }}
        >
          {[0, 1, 2, 3, 4].map((i) => (
            <div key={i} className="gridline" style={{ top: i * 25 + '%' }}>
              <span>{max - (i * max) / 4}%</span>
            </div>
          ))}
          <svg viewBox="0 0 600 160" preserveAspectRatio="none">
            <defs>
              <linearGradient id="area" x2="0" y2="1">
                <stop stopColor="#0abaa3" stopOpacity=".3" />
                <stop offset="1" stopColor="#0abaa3" stopOpacity=".025" />
              </linearGradient>
            </defs>
            <path d={line + ' L600 160 H0Z'} fill="url(#area)" />
            <path
              d={line}
              fill="none"
              stroke="#08af9b"
              vectorEffect="non-scaling-stroke"
              strokeWidth="3"
            />
          </svg>
          {data.map((d, i) => (
            <div
              className="plotPoint"
              key={d.date}
              style={{ left: x(i) / 6 + '%', top: y(i) / 1.6 + '%' }}
            >
              {(days === 7 || hover === i || i === days - 1) && <i />}
              {(hover === i || (hover === null && i === days - 1)) && <b>{values[i]}%</b>}
            </div>
          ))}
          {data.map(
            (d, i) =>
              (i % Math.ceil(days / 7) === 0 || i === days - 1) && (
                <span key={i} className="axis" style={{ left: x(i) / 6 + '%' }}>
                  {dateText(d.date)}
                </span>
              ),
          )}
        </div>
      )}
    </section>
  )
}
const reasons: Record<string, string> = {
  OVERDUE: '예정 퇴실 시각을 넘겨 청소를 시작할 수 없습니다.',
  OUT_OF_ORDER: '시설 고장으로 객실 판매가 중지되었습니다.',
  READY_DELAYED: '다음 고객의 입실 준비가 지연될 수 있습니다.',
  CLEANING_DELAYED: '청소 직원 배정을 기다리고 있습니다.',
  ALTERNATIVE_ROOM_REVIEW: '시설 고장으로 대체 객실 검토가 필요합니다.',
}
export function AlertBell({ items, error }: { items?: Alert[]; error?: string }) {
  return (
    <>
      <button
        type="button"
        className="icon bell"
        aria-label="운영 경보"
        title="운영 경보"
        popoverTarget="alert-bubble"
      >
        <Bell />
        {!!items?.length && <b>{items.length}</b>}
      </button>
      <div
        id="alert-bubble"
        popover="auto"
        role="region"
        aria-label="실시간 운영 경보"
        onClick={(e) => {
          if ((e.target as Element).closest('a')) e.currentTarget.hidePopover()
        }}
      >
        <div className="sectionHead">
          <h2>운영 경보 {items && <small>{items.length}건</small>}</h2>
          <button
            className="icon"
            aria-label="운영 경보 닫기"
            popoverTarget="alert-bubble"
            popoverTargetAction="hide"
          >
            <X />
          </button>
        </div>
        {!items ? (
          <Pending error={error} />
        ) : items.length === 0 ? (
          <p className="empty">현재 운영 경보가 없습니다.</p>
        ) : (
          <ul>
            {items.map((item) => (
              <li key={item.roomNo + item.code + item.reservationNo}>
                <div className="row">
                  <strong>{item.roomNo}호</strong>
                  <Badge code={item.code} />
                  {item.reservationNo && (
                    <a href={'#trace/' + item.reservationNo} title="프로세스 추적">
                      {item.reservationNo} <ChevronRight size={14} />
                    </a>
                  )}
                </div>
                <p>{reasons[item.code]}</p>
              </li>
            ))}
          </ul>
        )}
        <a className="alert-all" href="#alerts">운영 경보 전체 보기 <ChevronRight size={16} /></a>
      </div>
    </>
  )
}
function Alerts({ items, rooms }: { items: Alert[]; rooms: Room[] }) {
  useEffect(() => {
    // The overview may still be loading when a different tab follows the link.
    if (location.hash === '#alerts') document.getElementById('alerts')?.scrollIntoView()
  }, [])
  const [type, set] = useFilter('alert-type'),
    [q, find] = useFilter('alert-query'),
    [detail, open] = useState<Alert>()
  const room = rooms.find((r) => r.roomNo === detail?.roomNo)
  const filtered = items.filter(
    (a) =>
      (!type || type === a.code) &&
      [a.roomNo, a.reservationNo, label(a.code)].join(' ').toUpperCase().includes(q.toUpperCase()),
  )
  return (
    <section id="alerts">
      <div className="sectionHead">
        <h2>
          <BellRing />
          실시간 운영 경보 <small>{items.length}</small>
        </h2>
        <div className="row">
          <Filter value={type} change={set} all="전체 유형" options={Object.keys(reasons)} />
          <Find value={q} onChange={find} placeholder="객실 · 예약번호" />
        </div>
      </div>
      <Grid
        rows={filtered}
        id={(a) => a.roomNo + a.code + a.reservationNo}
        onRow={open}
        columns={[
          ['경보 유형', (a) => label(a.code), (a) => <Badge code={a.code} />],
          ['객실', (a) => a.roomNo, (a) => <strong>{a.roomNo}호</strong>],
          ['경보 내용', (a) => reasons[a.code], (a) => reasons[a.code]],
          ['예약번호', (a) => a.reservationNo ?? '', (a) => a.reservationNo ?? '—'],
        ]}
      />
      {detail && (
        <Modal title={label(detail.code)} close={() => open(undefined)}>
          <p>{reasons[detail.code]}</p>
          {room && <RoomFacts room={room} />}
          {detail.reservationNo ? (
            <TraceLink no={detail.reservationNo} />
          ) : (
            <a className="btn" href="#rooms">
              객실 현황 보기
            </a>
          )}
        </Modal>
      )}
    </section>
  )
}
function Feed() {
  const { recent, day } = useWorkspace()
  const [entry, open] = useState<Trace>()
  return (
    <section className="feed">
      <div className="sectionHead">
        <h2>최근 업무 이벤트</h2>
        <a href="#trace">
          프로세스 추적
          <ChevronRight />
        </a>
      </div>
      {recent.slice(0, 5).map((e) => (
        <button key={e.seq} onClick={() => open(e)}>
          <time title={e.virtualAt}>
            {e.virtualAt.startsWith(day)
              ? e.virtualAt.slice(11, 19)
              : dateText(e.virtualAt) + ' ' + e.virtualAt.slice(11, 16)}
          </time>
          <Badge code={e.actorType} />
          <strong>{label(e.eventType)}</strong>
          <ChevronRight />
        </button>
      ))}
      {!recent.length && <Empty />}
      {entry && <TraceModal entry={entry} close={() => open(undefined)} />}
    </section>
  )
}
export function Overview({ summary }: { summary: { value?: Summary; error?: string } }) {
  const rooms = useData<Room[]>('operations/rooms')
  if (!summary.value || !rooms.value) return <Pending error={summary.error || rooms.error} />
  const { metrics: m, workload: w, alerts } = summary.value
  const cards = [
    [
      '객실 점유율',
      BedDouble,
      'green',
      Math.round(100 * m.occupancyRate),
      '%',
      m.occupied + '실 투숙 / 전체 ' + m.rooms + '실',
    ],
    ['오늘 입실', LogIn, 'blue', w.checkedInToday, '건', '입실 예정 ' + w.arrivalsToday + '건'],
    ['오늘 퇴실', LogOut, 'purple', w.checkedOutToday, '건', '퇴실 예정 ' + w.departuresToday + '건'],
    ['노쇼', UserRoundX, 'orange', w.noShows, '건', '누적 미입실'],
    ['무단 지연', AlarmClock, 'red', w.overdue, '건', '퇴실 시각 초과'],
    ['청소 대기', Brush, 'cyan', w.waiting, '실', '청소 진행 ' + w.inProgress + '실'],
    ['판매 중지', Ban, 'gray', w.stopped, '실', '전체 ' + m.rooms + '실 기준'],
  ] as const
  return (
    <>
      <section className="metrics">
        {cards.map(([name, Icon, color, value, unit, desc]) => (
          <div key={name}>
            <div className="metricName">
              <span className={color}>
                <Icon />
              </span>
              {name}
            </div>
            <strong>
              {value}
              <small>{unit}</small>
            </strong>
            <p>{desc}</p>
          </div>
        ))}
      </section>
      <div className="split">
        <Trend />
        <RoomChart rooms={rooms.value} />
      </div>
      <div className="split lower">
        <Alerts items={alerts} rooms={rooms.value} />
        <Feed />
      </div>
    </>
  )
}
