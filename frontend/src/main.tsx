import { useAi } from './ai'
import { AiChat, FloatingAi } from './chat'
import { AiUsage } from './usage'
import { Guest } from './guest'
import { Reservations, Payments, Stats, Events } from './reports'
import { useEffect, useState, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import {
  Activity,
  BarChart3,
  BedDouble,
  Bell,
  Building2,
  CalendarDays,
  CalendarRange,
  ChevronDown,
  ChevronRight,
  CircleHelp,
  Clock3,
  CreditCard,
  Files,
  FlaskConical,
  LayoutDashboard,
  MessagesSquare,
  Network,
  Pause,
  Pencil,
  Play,
  RefreshCw,
  RotateCcw,
  Route,
  SkipForward,
  Sparkles,
  Sunrise,
  Users,
  X,
  Check,
  PanelLeft,
  ClipboardList,
} from 'lucide-react'
import {
  Hotel,
  useHotel,
  useSession,
  useWorkspace,
  useData,
  type Summary,
  type Session,
  shift,
} from './api'
import { Modal } from './ui'
import { Overview } from './overview'
import { Rooms, Calendar, Process } from './operations'
import '@fontsource-variable/pretendard/dynamic-subset.css'
import './style.css'
import './ai.css'

const tabs = [
  ['overview', '운영 현황', LayoutDashboard],
  ['rooms', '객실 현황', BedDouble],
  ['calendar', '배정 캘린더', CalendarRange],
  ['trace', '프로세스 추적', Route],
] as const
const groups = [
  ['체험', [['guest', '고객 체험', Users]]],
  ['운영 관리', tabs],
  [
    '데이터 조회',
    [
      ['reservations', '예약 & 투숙 조회', ClipboardList],
      ['payments', '결제 및 환불 내역', CreditCard],
      ['stats', '운영 통계', BarChart3],
      ['events', '이벤트 로그', Files],
    ],
  ],
  [
    'AI 분석',
    [
      ['chat', 'AI 분석 챗봇', MessagesSquare],
      ['usage', 'AI API 현황', Activity],
      ['ax', 'AX 비교', Network],
    ],
  ],
] as const
const routes = groups.flatMap(
  ([, items]) => [...items] as readonly (readonly [string, string, typeof Users])[],
)
function route() {
  const [id, no] = location.hash.slice(1).split('/')
  return {
    id: id !== 'guest' && routes.some((t) => t[0] === id) ? id : 'overview',
    no: /^R\d+$/.test(no) ? no : '',
  }
}
function Brand() {
  return (
    <div className="brand">
      <svg width="32" height="34" viewBox="0 0 32 34" fill="currentColor">
        <path d="M1 8 9 4v12l6-3v8l-6 3v6l-8 4zM17 4l8-4v25l-8 4z" />
        <path opacity=".58" d="m26 1 5 3v25l-5-4zM10 5l5 3v4l-5 2z" />
      </svg>
      HotelFlow <small>AX</small>
    </div>
  )
}
function Sidebar({ active, close, guest }: { active: string; close: () => void; guest: () => void }) {
  const [collapsed, fold] = useState<string[]>([])
  return (
    <aside>
      <Brand />
      <nav>
        {groups.map(([group, items]) => (
          <div key={group}>
            <button
              className="group"
              onClick={() =>
                fold(
                  collapsed.includes(group)
                    ? collapsed.filter((v) => v !== group)
                    : [...collapsed, group],
                )
              }
            >
              {group}
              {collapsed.includes(group) ? <ChevronRight /> : <ChevronDown />}
            </button>
            {!collapsed.includes(group) &&
              items.map(([id, title, Icon]) => (
                <a
                  key={id}
                  href={'#' + id}
                  aria-haspopup={id === 'guest' ? 'dialog' : undefined}
                  onClick={(e) => {
                    close()
                    if (id === 'guest') {
                      e.preventDefault()
                      guest()
                    }
                  }}
                  className={active === id ? 'active' : ''}
                >
                  <Icon />
                  {title}
                  {id === 'ax' && <small>예정</small>}
                </a>
              ))}
          </div>
        ))}
      </nav>
      <img className="skyline" src="/skyline.svg" alt="" />
    </aside>
  )
}
function HotelName() {
  const { box, busy, command } = useWorkspace()
  const [name, edit] = useState<string | null>(null)
  if (name !== null)
    return (
      <form
        className="rename"
        onSubmit={async (e) => {
          e.preventDefault()
          if (name.trim() && (await command('rename', { hotelName: name.trim() }))) edit(null)
        }}
      >
        <input
          aria-label="호텔명"
          maxLength={40}
          value={name}
          autoFocus
          onFocus={(e) => e.target.select()}
          onKeyDown={(e) => {
            if (e.key === 'Escape') edit(null)
          }}
          onChange={(e) => edit(e.target.value)}
        />
        <button className="icon" aria-label="저장" disabled={busy || !name.trim()}>
          <Check />
        </button>
        <button type="button" className="icon" aria-label="취소" onClick={() => edit(null)}>
          <X />
        </button>
      </form>
    )
  return (
    <button className="hotel" onClick={() => edit(box.hotelName)} title="호텔명 편집">
      <Building2 />
      <strong>{box.hotelName}</strong>
      <Pencil size={14} />
    </button>
  )
}
function Controls() {
  const { box, day, busy, command } = useWorkspace()
  const [modal, open] = useState(''),
    [target, date] = useState('')
  const running = box.simState === 'RUNNING'
  const close = () => open('')
  const run = (path: string, body?: unknown) => {
    close()
    command(path, body)
  }
  return (
    <>
      <fieldset disabled={busy} className="controls">
        <div className="clock">
          <Clock3 />
          <div>
            <span>가상 시간</span>
            <b>
              {day.replaceAll('-', '.')} <strong>{box.virtualNow.slice(11, 19)}</strong>
            </b>
          </div>
        </div>
        <button
          className="play"
          title={running ? '일시정지' : '재생'}
          onClick={() => run(running ? 'pause' : 'play')}
        >
          {running ? <Pause fill="currentColor" /> : <Play fill="currentColor" />}
        </button>
        <div className="seg">
          {[0.5, 1, 2, 3].map((n) => (
            <button
              key={n}
              title={'1초=' + (n === 3 ? '1시간' : n * 20 + '분')}
              aria-pressed={box.simSpeed === n}
              onClick={() => run('speed', { speed: n })}
            >
              {n}x
            </button>
          ))}
        </div>
        <i />
        <div className="seg">
          {[6, 12, 24].map((n) => (
            <button key={n} onClick={() => run('advance', { minutes: n * 60 })}>
              +{n}h
            </button>
          ))}
        </div>
        <button
          className="tool"
          title="지정 시각 이동"
          onClick={() => {
            date(shift(day, 1) + 'T09:00')
            open('지정 시각 이동')
          }}
        >
          <CalendarDays />
          <span>시간 이동</span>
        </button>
        <button className="tool" title="다음 이벤트" onClick={() => run('next-event')}>
          <SkipForward />
          <span>다음 이벤트</span>
        </button>
        <button className="tool" title="다음 날 09시" onClick={() => run('next-day')}>
          <Sunrise />
          <span>다음 날</span>
        </button>
        <button
          className="tool scenario"
          popoverTarget="crisis-menu"
          onClick={(e) => {
            const rect = e.currentTarget.getBoundingClientRect()
            const popover = document.getElementById('crisis-menu')!
            popover.style.top = Math.max(8, Math.min(rect.bottom + 7, innerHeight - 245)) + 'px'
            popover.style.right = Math.max(8, Math.min(innerWidth - rect.right, innerWidth - 388)) + 'px'
          }}
        >
          <FlaskConical />
          위기 상황 발생
          <ChevronDown size={14} />
        </button>
        <div id="crisis-menu" popover="auto">
          {[
            [
              'CLEANING',
              '무단 퇴실 지연 & 청소 병목 유발',
              '이틀 뒤 15시로 이동해 청소 대기와 입실 지연 재현',
            ],
            ['FACILITY', '객실 시설 고장(판매 중지) 발생', '객실 1곳 판매 중지 및 대체 객실 검토 경보'],
            ['RUSH', '체크인 · 현장 방문 러시 유발', '가용 객실 최대 5곳에 가상 고객 즉시 입실'],
          ].map(([key, title, description]) => (
            <button
              key={key}
              onClick={(e) => {
                e.currentTarget.parentElement?.hidePopover()
                run('presets/' + key)
              }}
            >
              <strong>{title}</strong>
              <span>{description}</span>
            </button>
          ))}
        </div>
        <button
          className="tool"
          title="처음부터 초기화"
          aria-label="처음부터 초기화"
          onClick={() => open('처음부터 초기화')}
        >
          <RotateCcw />
          <span>처음부터 초기화</span>
        </button>
      </fieldset>
      {modal && (
        <Modal title={modal} close={close}>
          {modal === '지정 시각 이동' ? (
            <form
              onSubmit={(e) => {
                e.preventDefault()
                run('advance', { target })
              }}
            >
              <p>현재 가상 시각부터 최대 7일 후까지 이동할 수 있습니다.</p>
              <input
                aria-label="지정 시각"
                type="datetime-local"
                required
                value={target}
                min={box.virtualNow.slice(0, 16)}
                max={shift(day, 7) + box.virtualNow.slice(10, 16)}
                onChange={(e) => date(e.target.value)}
              />
              <button className="btn primary">이동</button>
            </form>
          ) : (
            <>
              <p>
                현재 호텔명, 예약, 운영 이력과 AI 대화가 삭제됩니다. 새 샌드박스로 시작할까요? 되돌릴 수
                없습니다.
              </p>
              <div className="row">
                <button className="btn" onClick={close}>
                  취소
                </button>
                <button className="btn danger" onClick={() => run('reset')}>
                  초기화 확인
                </button>
              </div>
            </>
          )}
        </Modal>
      )}
    </>
  )
}
function App({
  session,
  expire,
  reset,
}: {
  session: Session
  expire: () => void
  reset: (s: Session) => void
}) {
  const hotel = useHotel(session, expire, reset)
  return (
    <Hotel.Provider value={hotel}>
      <Layout />
    </Hotel.Provider>
  )
}
function Layout() {
  const [{ id, no }, navigate] = useState(route)
  const [menu, toggle] = useState(false),
    [help, show] = useState(false)
  const { stream, refresh, notice, tell, busy, box, command } = useWorkspace()
  const [guest, setGuest] = useState<'resume' | 'keep' | null>(null)
  async function openGuest() {
    if (busy || guest) return
    const running = box.simState === 'RUNNING'
    if (running && !(await command('pause'))) return
    setGuest(running ? 'resume' : 'keep')
  }
  function closeGuest() {
    setGuest(null)
    if (guest === 'resume') void command('play')
  }
  useEffect(() => {
    if (location.hash === '#guest') {
      history.replaceState(null, '', '#overview')
      void openGuest()
    }
  }, [])
  const summary = useData<Summary>('operations/summary')
  const alerts = summary.value?.alerts.length
  useEffect(() => {
    const move = () => {
      navigate(route())
      window.scrollTo(0, 0)
    }
    window.addEventListener('hashchange', move)
    return () => window.removeEventListener('hashchange', move)
  }, [])
  const ai = useAi(id)
  const pages: Record<string, ReactNode> = {
    chat: <AiChat ai={ai} />,
    usage: <AiUsage ai={ai} />,
    reservations: <Reservations />,
    payments: <Payments />,
    stats: <Stats />,
    events: <Events />,
    overview: <Overview summary={summary} />,
    rooms: <Rooms />,
    calendar: <Calendar />,
    trace: <Process key={no} no={no} />,
  }
  return (
    <div className={menu ? 'shell toggled' : 'shell'}>
      <Sidebar
        active={id}
        guest={openGuest}
        close={() => {
          if (innerWidth <= 960) toggle(false)
        }}
      />
      <div className="veil" onClick={() => toggle(false)} />
      <main>
        <header>
          <button className="icon menu" title="메뉴" onClick={() => toggle(!menu)}>
            <PanelLeft />
          </button>
          <HotelName />
          <span className={'connection ' + (stream === '실시간 연결' ? 'live' : '')} role="status">
            <i />
            {stream}
          </span>
          <button
            className="icon bell"
            title="운영 경보"
            onClick={() => {
              location.hash = 'overview'
              setTimeout(
                () => document.getElementById('alerts')?.scrollIntoView({ behavior: 'smooth' }),
                120,
              )
            }}
          >
            <Bell />
            {!!alerts && <b>{alerts}</b>}
          </button>
          <button title="도움말" className="icon" onClick={() => show(true)}>
            <CircleHelp />
          </button>
        </header>
        <Controls />
        <div className="tabs">
          {[...tabs, ...groups[2][1]].map(([path, name, Icon]) => (
            <a href={'#' + path} key={path} className={id === path ? 'selected' : ''}>
              <Icon />
              {name}
            </a>
          ))}
        </div>
        <div className="content">
          <div className="heading">
            <h1>{routes.find((t) => t[0] === id)?.[1]}</h1>
            <span className={box.simState === 'RUNNING' ? 'updated running' : 'updated'}>
              {busy ? '처리 중…' : box.simState === 'RUNNING' ? '시뮬레이션 진행 중' : '일시정지'}
            </span>
            <button
              onClick={() => {
                refresh()
                void ai.reload()
                tell('최신 데이터를 요청했습니다.')
              }}
              className="btn"
            >
              <RefreshCw />
              새로고침
            </button>
          </div>
          {pages[id] ?? (
            <section className="empty">
              <Sparkles />이 메뉴는 Phase 4에서 연결됩니다.
              <a href="#overview">운영 현황으로 이동</a>
            </section>
          )}
        </div>
        {id !== 'chat' && <FloatingAi ai={ai} />}
      </main>
      {guest && <Guest resume={guest === 'resume'} close={closeGuest} />}
      {help && (
        <Modal title="시뮬레이션 도움말" close={() => show(false)}>
          <p>1x에서는 실제 1초가 가상 20분입니다. 시간 이동을 해도 중간 업무는 순서대로 처리됩니다.</p>
          <p>
            위기 상황에서 청소 병목을 선택하면 이틀 뒤 15시까지 사건을 처리합니다. 예약번호를 누르면 처리
            과정을 추적할 수 있습니다.
          </p>
          <p>
            마지막 활동부터 최대 14일간 이 브라우저에서 복원할 수 있습니다. 초기화하면 이전 데이터가
            삭제됩니다.
          </p>
        </Modal>
      )}
      {notice && (
        <button role="status" className="toast" onClick={() => tell('')}>
          <span>{notice}</span>
          <X />
        </button>
      )}
    </div>
  )
}
function Root() {
  const { session, error, load, reset } = useSession()
  return session ? (
    <App key={session.sandbox.sandboxId} session={session} reset={reset} expire={load} />
  ) : (
    <div className="splash">
      <Brand />
      {error || '호텔 운영 정보를 불러오고 있습니다…'}
      {error && (
        <button className="btn" onClick={load}>
          다시 연결
        </button>
      )}
    </div>
  )
}
createRoot(document.getElementById('root')!).render(<Root />)
