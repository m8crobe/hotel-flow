import { useEffect, useState, useRef, type ReactNode } from 'react'
import { ArrowDownUp, ArrowDown, ArrowUp, X, Search, ChevronRight, Route, Inbox } from 'lucide-react'
import { useWorkspace, useData, type Stay, type Room, type Trace, time } from './api'
export const names: Record<string, string> = {
  ARRIVAL: '오늘 입실 예정',
  DEPARTURE: '오늘 퇴실 예정',
  IN_HOUSE: '투숙 중',
  PENALTY: '위약금',
  CHANGE_PENALTY: '변경 위약금',
  penalty: '위약금',
  'STD-D': '스탠다드 더블',
  'STD-T': '스탠다드 트윈',
  'DLX-D': '디럭스 더블',
  'DLX-T': '디럭스 트윈',
  'DLX-F': '패밀리룸',
  'STE-K': '스위트',
  'STE-F': '프레지덴셜 스위트',
  STD: '스탠다드',
  DLX: '디럭스',
  FAM: '패밀리',
  STE: '스위트',
  PRE: '프레지덴셜',
  USER: '실제 사용자',
  VIRTUAL_GUEST: '가상 고객',
  VIRTUAL_STAFF: '가상 직원',
  SYSTEM: '시스템',
  COMPLETED: '퇴실 완료',
  CONFIRMED: '예약 확정',
  CHECKED_IN: '투숙 중',
  CANCELLED: '예약 취소',
  NO_SHOW: '노쇼',
  SUCCESS: '성공',
  REJECTED: '거절',
  VACANT: '공실',
  OCCUPIED: '투숙 중',
  CLEAN: '청소 완료',
  DIRTY: '청소 필요',
  CLEANING: '청소 중',
  NORMAL: '정상',
  OUT_OF_ORDER: '시설 고장',
  OPEN: '판매 중',
  STOPPED: '판매 중지',
  WAITING: '대기',
  IN_PROGRESS: '진행 중',
  DONE: '완료',
  IDLE: '대기 중',
  BUSY: '업무 중',
  OVERDUE: '무단 퇴실 지연',
  READY_DELAYED: '입실 준비 지연',
  CLEANING_DELAYED: '청소 지연',
  ALTERNATIVE_ROOM_REVIEW: '대체 객실 검토',
  RESERVED: '예약 확정',
  ROOM_HELD: '객실 확보',
  PAYMENT: '모의 결제',
  ROOM_ASSIGNED: '호실 배정',
  CHECK_IN: '체크인',
  REFUND: '환불',
  CHECK_OUT: '체크아웃',
  CLEANING_QUEUED: '청소 대기 등록',
  CLEANING_STARTED: '청소 시작',
  CLEANING_DONE: '청소 완료',
  ADDITIONAL: '추가 결제',
  FACILITY_FAILURE: '시설 고장',
  FACILITY_RESTORED: '시설 복구',
  CLOCK_CHANGED: '가상 시간 변경',
  options: '선택 이벤트',
  EARLY: '얼리 체크인',
  LATE: '레이트 체크아웃',
  reservationNos: '예약번호',
  USER_PLAN: '고객 이벤트 신청',
  USER_ARRIVAL: '고객 입실 요청',
  USER_EXIT: '고객 퇴실 요청',
  USER_EXTEND: '고객 연장 요청',
  USER_LATE: '고객 레이트 체크아웃 요청',
  CRISIS_CLEANING: '퇴실 지연과 청소 병목',
  CRISIS_FACILITY: '시설 고장 발생',
  CRISIS_RUSH: '체크인 및 현장 방문 러시',
  CLEANING_BOTTLENECK: '청소 병목 시나리오',
  ARRIVED: '도착',
  FRONT_STARTED: '프런트 접수',
  FRONT_DONE: '프런트 처리 완료',
  GUEST_PROFILE: '고객 유형',
  WALK_IN: '현장 즉시입실',
  DEMAND_LOST: '판매 실패',
  EXTENDED: '숙박 연장',
  ROOM_READY: '입실 준비 완료',
  LATE_CHECK_OUT: '레이트 체크아웃',
  EARLY_CHECK_IN: '얼리 체크인',
  EXTEND: '연장 신청',
  CHANGE: '예약 변경',
  CHANGED: '예약 변경',
  MOVED: '객실 이동',
  BOOK: '예약 요청',
  CANCEL: '예약 취소 요청',
  COUPLE: '커플',
  FAMILY: '가족',
  BUSINESS: '출장',
  IMPULSE: '즉흥 방문',
  status: '상태',
  due: '퇴실 예정',
  product: '상품',
  room: '객실',
  amount: '금액',
  count: '인원',
  overdue: '무단 지연',
  readyDelayed: '준비 지연',
  reason: '사유',
  balance: '정산액',
  staff: '직원',
  cleaning: '청소',
  minutes: '소요 시간',
  facility: '시설',
  sale: '판매',
  state: '시뮬레이션',
  speed: '배속',
  virtualNow: '가상 시각',
  RUNNING: '진행 중',
  PAUSED: '일시정지',
  rooms: '대상 객실',
  delayedCheckout: '지연 퇴실',
  nextArrival: '다음 입실',
  NO_ROOM_AVAILABLE: '가용 객실 부족',
  ROOM_NOT_READY: '입실 준비 중',
  SOLD_OUT: '매진',
  PRICE: '예산 초과',
  EXTENSION_CONFLICT: '다음 배정과 충돌',
  LATE_CONFLICT: '퇴실 일정 충돌',
  SIMULATION_FAULT: '자동 진행 중단',
  profile: '유형',
  occupancy: '점유',
  start: '시작',
  until: '종료',
  arrivedAt: '도착 시각',
  reviewRoom: '대상 객실',
  true: '예',
  false: '아니요',
}
export const label = (s: string) => (Object.hasOwn(names, s) ? names[s] : s)
export const tone = (s: string) =>
  ['OCCUPIED', 'USER', 'IN_PROGRESS', 'CLEANING', 'BUSY', 'CHECKED_IN'].includes(s)
    ? 'blue'
    : ['OUT_OF_ORDER', 'OVERDUE', 'REJECTED', 'STOPPED', 'NO_SHOW', 'CANCELLED'].includes(s)
      ? 'red'
      : ['READY_DELAYED', 'WAITING', 'DIRTY', 'CLEANING_DELAYED', 'ALTERNATIVE_ROOM_REVIEW'].includes(s)
        ? 'orange'
        : ['VACANT', 'SYSTEM', 'IDLE', 'COMPLETED'].includes(s)
          ? 'gray'
          : ['CONFIRMED', 'VIRTUAL_STAFF'].includes(s)
            ? 'purple'
            : 'green'
export function Badge({ code, children }: { code: string; children?: ReactNode }) {
  return <span className={'badge ' + tone(code)}>{children ?? label(code)}</span>
}
export function Find({
  value,
  onChange,
  placeholder = '검색',
}: {
  value: string
  onChange: (s: string) => void
  placeholder?: string
}) {
  return (
    <label className="find">
      <Search size={15} />
      <input
        aria-label={placeholder}
        type="search"
        placeholder={placeholder}
        value={value}
        onChange={(e) => onChange(e.target.value)}
      />
    </label>
  )
}
export function Filter({
  value,
  change,
  options,
  all,
}: {
  value: string
  change: (v: string) => void
  options: string[]
  all: string
}) {
  return (
    <select value={value} aria-label={all} onChange={(e) => change(e.target.value)}>
      <option value="">{all}</option>
      {options.map((o) => (
        <option key={o} value={o}>
          {label(o)}
        </option>
      ))}
    </select>
  )
}
export function Pending({ error }: { error?: string }) {
  const { refresh } = useWorkspace()
  return (
    <div className="empty">
      {error ?? '불러오는 중…'}
      {error && <button onClick={refresh}>다시 조회</button>}
    </div>
  )
}
export function Empty() {
  return (
    <div className="empty">
      <Inbox />
      표시할 항목이 없습니다.
    </div>
  )
}
export type Column<T> = [string, (v: T) => string | number, (v: T) => ReactNode]
export function Grid<T>({
  rows,
  columns,
  onRow,
  id,
}: {
  rows: T[]
  columns: Column<T>[]
  onRow: (v: T) => void
  id: (v: T) => string | number
}) {
  const [[col, dir], sort] = useState([-1, 1])
  const data =
    col < 0
      ? rows
      : [...rows].sort(
          (a, b) =>
            dir *
            String(columns[col][1](a)).localeCompare(String(columns[col][1](b)), 'ko', {
              numeric: true,
            }),
        )
  return (
    <div className="scroll">
      <table>
        <thead>
          <tr>
            {columns.map(([title], i) => {
              const Icon = col !== i ? ArrowDownUp : dir === 1 ? ArrowUp : ArrowDown
              return (
                <th key={title}>
                  <button onClick={() => sort([i, i === col ? -dir : 1])}>
                    {title}
                    <Icon size={12} />
                  </button>
                </th>
              )
            })}
            <th />
          </tr>
        </thead>
        <tbody>
          {data.map((r) => (
            <tr key={id(r)} onClick={() => onRow(r)}>
              {columns.map(([key, , render]) => (
                <td key={key}>{render(r)}</td>
              ))}
              <td>
                <button className="icon" aria-label={id(r) + ' 상세 보기'}>
                  <ChevronRight size={16} />
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {!rows.length && <Empty />}
    </div>
  )
}
export function Modal({ title, close, children }: { title: string; close: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const d = ref.current!
    d.showModal()
    return () => d.close()
  }, [])
  return (
    <dialog
      ref={ref}
      onCancel={(e) => {
        e.preventDefault()
        e.stopPropagation()
        close()
      }}
      onClick={(e) => {
        if (e.target === ref.current) close()
      }}
      aria-label={title}
    >
      <div>
        <div className="modalTitle">
          <h2>{title}</h2>
          <button className="icon" aria-label="닫기" onClick={close}>
            <X size={20} />
          </button>
        </div>
        {children}
      </div>
    </dialog>
  )
}
export function Facts({ items }: { items: Record<string, ReactNode> }) {
  return (
    <dl>
      {Object.entries(items).map(([k, v]) => (
        <div key={k}>
          <dt>{k}</dt>
          <dd>{v ?? '—'}</dd>
        </div>
      ))}
    </dl>
  )
}
export function TraceLink({ no }: { no: string }) {
  return (
    <a className="btn primary" href={'#trace/' + no}>
      <Route size={16} />
      프로세스 추적
    </a>
  )
}
export function StayModal({ no, close }: { no: string; close: () => void }) {
  const { value: r, error } = useData<Stay>('operations/reservations/' + no)
  return (
    <Modal title={'예약 상세 · ' + no} close={close}>
      {r ? (
        <>
          <Facts
            items={{
              '예약 상태': <Badge code={r.status} />,
              '예약 주체': <Badge code={r.actorType} />,
              객실: r.roomNo + '호 · ' + label(r.product) + (r.roomProvisional ? ' (임시 확보)' : ''),
              '투숙 인원': r.guestCount + '명',
              입실일: r.arrivalDate,
              '퇴실 예정': time(r.dueAt),
              '실제 입실': time(r.enteredAt),
              '실제 퇴실': time(r.exitedAt),
              지연: r.overdue ? '무단 퇴실 지연' : r.readyDelayed ? '입실 준비 지연' : '없음',
            }}
          />
          <TraceLink no={no} />
        </>
      ) : (
        <Pending error={error} />
      )}
    </Modal>
  )
}
export function RoomFacts({ room: r }: { room: Room }) {
  return (
    <Facts
      items={{
        객실: r.roomNo + '호 · ' + label(r.product),
        '점유 상태': <Badge code={r.occupancyStatus} />,
        '청소 상태': <Badge code={r.cleaningStatus} />,
        '시설 상태': <Badge code={r.facilityStatus} />,
        '판매 상태': <Badge code={r.saleStatus} />,
        ...(r.assigned === undefined
          ? {}
          : { '1박 기준 배정': r.assigned ? '호실 배정됨' : '확정 배정 없음' }),
        '퇴실 지연': r.delayed ? '지연' : '없음',
      }}
    />
  )
}
function formatValue(key: string, value: unknown) {
  if (Array.isArray(value)) return value.map((item) => label(String(item))).join(', ')
  if (typeof value === 'number') {
    if (['amount', 'balance', 'penalty', 'refund', 'additional'].includes(key))
      return value.toLocaleString('ko-KR') + '원'
    if (key === 'count') return value + '명'
    if (key === 'minutes') return value + '분'
    if (key === 'room') return value + '호'
  }
  if (typeof value === 'string' && /^\d{4}-\d\d-\d\dT/.test(value)) return time(value)
  return label(String(value))
}

function changes(data: Trace['afterData']) {
  return (
    Object.entries(data)
      .map(([key, value]) => label(key) + ' ' + formatValue(key, value))
      .join(' · ') || '—'
  )
}

// Keep the timeline compact. The detail dialog retains both complete projections.
export function delta({ beforeData: before, afterData: after }: Trace) {
  const fields = Object.keys(after).filter((k) => before[k] !== after[k])
  return (
    fields
      .map((k) => {
        const previous = Object.hasOwn(before, k) ? formatValue(k, before[k]) + ' → ' : ''
        return label(k) + ' ' + previous + formatValue(k, after[k])
      })
      .join(' · ') || changes(after)
  )
}
export function TraceModal({
  entry: t,
  close,
  link = true,
}: {
  entry: Trace
  close: () => void
  link?: boolean
}) {
  return (
    <Modal title={label(t.eventType)} close={close}>
      <Facts
        items={{
          예약번호: t.reservationNo,
          '가상 시각': t.virtualAt.slice(0, 19).replace('T', ' '),
          '실행 주체': (
            <Badge code={t.actorType}>
              {label(t.actorType)} · {t.actorType}
            </Badge>
          ),
          결과: <Badge code={t.result} />,
          '변경 전': changes(t.beforeData),
          '변경 후': changes(t.afterData),
          '이벤트 순번': t.seq,
          '연결 ID': t.correlationId,
        }}
      />
      {link && t.reservationNo && <TraceLink no={t.reservationNo} />}
    </Modal>
  )
}
