import { useState, useRef, useId, type ComponentProps } from 'react'
import { Clock3, CalendarDays, Route, Check } from 'lucide-react'
import { api, ApiError, shift, time, useWorkspace, useData, type Stay } from './api'
import { Modal, Badge, Facts, Pending, Empty, label } from './ui'
type Offer = {
  product: {
    code: string
    name: string
    basePrice: number
    standardOccupancy: number
    maxOccupancy: number
  }
  available: number
  readyNow: number
  vacant: number
  heldBack: boolean
  walkInHeldBack: boolean
  quote: {
    total: number
    nights: { total: number; basePrice: number; extraBedFee: number; weekendCharge: number }[]
  }
}
type Booking = Stay & {
  guestName: string
  specialRequest: string | null
  roomTotal: number
  fees: number
}
type Effect = { penalty: number; refund: number; additional: number }
export const money = (n: number) => n.toLocaleString('ko-KR') + '원'
const capacityMessage = '단일 객실 최대 수용 인원을 초과합니다. 객실을 나누어 각각 예약해 주세요.'
const events = [
  ['EARLY', '얼리 체크인'],
  ['LATE', '레이트 체크아웃'],
  ['OVERDUE', '무단 퇴실 지연'],
  ['EXTEND', '숙박 연장'],
] as const
type Product = Offer['product']

function useProduct(count: number, initial = '', offers?: Offer[]) {
  const catalog = useData<Product[]>('rooms/products')
  const [choice, pick] = useState(initial)
  const products = [...(catalog.value ?? [])].sort((a, b) => a.basePrice - b.basePrice)
  const fits = products.filter((p) => p.maxOccupancy >= count)
  const available = fits.find((p) => offers?.some((o) => o.product.code === p.code && o.available > 0))
  const code = fits.find((p) => p.code === choice)?.code ?? available?.code ?? fits[0]?.code ?? ''
  const exceeded = products.length > 0 && !code
  const field = (
    <label>
      객실 종류
      <select aria-label="객실 종류" value={code} onChange={(e) => pick(e.target.value)}>
        {!code && (
          <option value="" disabled>
            {exceeded ? '수용 가능한 객실 없음' : '객실 조회 중…'}
          </option>
        )}
        {products.map((p) => {
          const disabled = count > p.maxOccupancy
          return (
            <option key={p.code} value={p.code} disabled={disabled}>
              {p.name}
              {disabled ? ' · 최대 ' + p.maxOccupancy + '인 초과' : ''}
            </option>
          )
        })}
      </select>
    </label>
  )
  return { code, field, exceeded, error: catalog.error }
}

// Disabled native controls cannot receive keyboard focus. Focus their wrapper to read the reason.
function GuestAction({ reason, children, ...props }: ComponentProps<'button'> & { reason: string }) {
  const hint = useId()
  return (
    <span
      className="guestAction"
      tabIndex={reason ? 0 : undefined}
      role={reason ? 'group' : undefined}
      aria-label={reason && typeof children === 'string' ? children : undefined}
      aria-describedby={reason ? hint : undefined}
    >
      <button {...props} disabled={!!reason} aria-describedby={reason ? hint : undefined}>
        {children}
      </button>
      {reason && (
        <span role="tooltip" id={hint}>
          {reason}
        </span>
      )}
    </span>
  )
}

function Estimate({ offer, today }: { offer: Offer; today: boolean }) {
  const { product, available, readyNow, quote } = offer
  const total = (field: 'basePrice' | 'extraBedFee' | 'weekendCharge') =>
    quote.nights.reduce((sum, d) => sum + d[field], 0)
  const bed = total('extraBedFee'),
    weekend = total('weekendCharge')
  return (
    <div className="estimate" aria-live="polite">
      <div>
        <strong>
          기준 {product.standardOccupancy}명 / 최대 {product.maxOccupancy}명
        </strong>
        <span>
          잔여 {available}실{today && ' · 즉시 입실 ' + readyNow + '실'}
        </span>
        <small>
          주말 {money(weekend)} · 시즌 {money(quote.total - total('basePrice') - bed - weekend)} · 엑스트라
          베드 {money(bed)}
        </small>
      </div>
      <div>
        {quote.nights.length}박 예상 총액<b>{money(quote.total)}</b>
      </div>
    </div>
  )
}
function Dates({
  arrival,
  departure,
  count,
  change,
}: {
  arrival: string
  departure: string
  count: string
  change: (a: string, b: string, n: string) => void
}) {
  const { day } = useWorkspace()
  return (
    <>
      <label>
        입실 날짜
        <input
          type="date"
          min={day}
          value={arrival}
          onChange={(e) => {
            const a = e.target.value
            if (a && a < '9999-12-31') change(a, departure > a ? departure : shift(a, 1), count)
          }}
        />
      </label>
      <label>
        체크아웃 날짜
        <input
          type="date"
          min={shift(arrival, 1)}
          value={departure}
          onChange={(e) => change(arrival, e.target.value, count)}
        />
      </label>
      <label>
        총 투숙 인원
        <select
          aria-label="투숙 인원"
          value={count}
          onChange={(e) => change(arrival, departure, e.target.value)}
        >
          {Array.from({ length: 10 }, (_, i) => i + 1).map((n) => (
            <option value={n} key={n}>
              {n}명
            </option>
          ))}
        </select>
      </label>
    </>
  )
}
type Submit = (path: string, msg: string, body?: unknown, method?: string) => Promise<boolean>
function Review({ r, close, submit }: { r: Booking; close: () => void; submit: Submit }) {
  const { token, expire, day } = useWorkspace()
  const [edit, mode] = useState(false)
  const [[arrival, departure, n], dates] = useState([
    r.arrivalDate,
    r.dueAt.slice(0, 10),
    String(r.guestCount),
  ])
  const choice = useProduct(Number(n), r.product)
  const product = choice.code
  const [effect, show] = useState<Effect>(),
    [error, fail] = useState(''),
    [busy, set] = useState(false)
  const path = 'reservations/' + r.reservationNo
  const body = edit
    ? { product, arrival, departure, guestCount: Number(n), specialRequest: r.specialRequest }
    : undefined
  async function preview() {
    set(true)
    fail('')
    try {
      show(await api<Effect>(token, path + '/preview', 'POST', body))
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) expire()
      else fail(e instanceof ApiError ? e.message : '미리보기 실패')
    } finally {
      set(false)
    }
  }
  return (
    <Modal title={'변경 / 취소 · ' + r.reservationNo} close={close}>
      <fieldset
        className="review"
        disabled={busy}
        onChange={() => {
          show(undefined)
          fail('')
        }}
      >
        <div className="seg">
          {['예약 취소', '예약 변경'].map((t, i) => (
            <button
              key={i}
              aria-pressed={edit === !!i}
              onClick={() => {
                mode(!!i)
                show(undefined)
                fail('')
              }}
            >
              {t}
            </button>
          ))}
        </div>
        {edit ? (
          <>
            {choice.field}
            {choice.exceeded && <p role="alert">{capacityMessage}</p>}
            <p>예약 변경 시 기존 연계 이벤트 신청이 해제됩니다.</p>
            <Dates {...{ arrival, departure, count: n, change: (...d) => dates(d) }} />
          </>
        ) : (
          <p>
            {label(r.product)} · {r.arrivalDate} ~ {r.dueAt.slice(0, 10)}
          </p>
        )}
        {error && <p role="alert">{error}</p>}
        {effect ? (
          <>
            <Facts
              items={{
                위약금: money(effect.penalty),
                환불: money(effect.refund),
                추가결제: money(effect.additional),
              }}
            />
            <p>가상 시각에 따라 확정 시 금액이 달라질 수 있습니다.</p>
            <button
              className="btn danger"
              onClick={async () => {
                set(true)
                close()
                await submit(
                  edit ? path : path + '/cancel',
                  edit ? '예약 변경' : '예약 취소',
                  body,
                  edit ? 'PATCH' : 'POST',
                )
              }}
            >
              {edit ? '변경 확정' : '취소 확정'}
            </button>
          </>
        ) : (
          <button
            disabled={edit && (!product || arrival < day || departure <= arrival)}
            className="btn primary"
            onClick={preview}
          >
            위약금 미리보기
          </button>
        )}
      </fieldset>
    </Modal>
  )
}
export function Guest({ resume, close }: { resume: boolean; close: () => void }) {
  const { token, day, box, tell, refresh, expire } = useWorkspace()
  const [[arrival, departure, people], dates] = useState([day, shift(day, 1), '2'])
  const [guestName, name] = useState(''),
    [specialRequest, note] = useState(''),
    [review, open] = useState<Booking>(),
    [busy, set] = useState(false),
    [options, choose] = useState<string[]>([])
  const guard = useRef(false)
  const today = arrival === day
  const hour = Number(box.virtualNow.slice(11, 13))
  const earlyAllowed = !today || hour < 15
  const selected = options.filter((o) => o !== 'EARLY' || earlyAllowed)
  const valid = arrival >= day && departure > arrival
  const list = useData<Offer[]>(
    valid
      ? 'rooms/availability?arrival=' + arrival + '&departure=' + departure + '&guestCount=' + people
      : '',
  )
  const product = useProduct(Number(people), '', list.value)
  const offer = list.value?.find((o) => o.product.code === product.code)
  const invalid = product.exceeded
    ? capacityMessage
    : arrival < day
      ? '입실 날짜는 가상 오늘부터 선택해 주세요.'
      : !valid
        ? '체크아웃 날짜는 입실 날짜보다 늦어야 합니다.'
        : product.error || list.error
  const heldReason = `동일 객실 상품에 물리 공실 ${offer?.vacant}실이 있으나, 기존 예약(미입실 보장/입실 예정) 수량 확보로 추가 판매가 불가합니다.`
  const bookingReason =
    invalid ||
    (!offer
      ? '객실 조회 중…'
      : offer.heldBack
        ? heldReason
        : offer.available <= 0
          ? '선택 기간 잔여 객실 없음'
          : '')
  const walkReason =
    bookingReason ||
    (!today
      ? '입실 날짜가 가상 오늘인 경우에만 가능'
      : !offer?.readyNow
        ? offer?.walkInHeldBack
          ? heldReason
          : '즉시 입실 가능한 청소 완료 공실 없음'
        : hour < 9 && selected.includes('EARLY')
          ? '얼리 체크인은 09시부터 가능'
          : '')
  const reason = bookingReason || (walkReason && '현장 방문 · ' + walkReason)
  const mine = useData<Booking[]>('reservations')
  const submit: Submit = async (path, msg, body, method = 'POST') => {
    if (guard.current) return false
    guard.current = true
    set(true)
    try {
      const r = await api<Booking>(token, path, method, body)
      tell(box.hotelName + ' · ' + r.reservationNo + ' · ' + msg + ' 완료')
      return true
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) expire()
      else tell(e instanceof ApiError ? e.message : '응답을 확인하지 못했습니다. 내 예약을 확인하세요.')
      return false
    } finally {
      refresh()
      close()
    }
  }
  function book(walk: boolean) {
    if (!offer || (walk ? walkReason : bookingReason)) return
    const query = selected.length ? '?events=' + selected.join(',') : ''
    const msg = (walk ? '현장 입실' : '예약') + ' 및 모의결제' + (query ? ' · 연계 이벤트 신청' : '')
    void submit((walk ? 'walk-ins' : 'reservations') + query, msg, {
      product: product.code,
      arrival,
      departure,
      guestCount: Number(people),
      guestName: guestName.trim() || null,
      specialRequest: specialRequest.trim() || null,
    })
  }
  return (
    <Modal
      title="고객 체험"
      close={() => {
        if (!guard.current && !review) close()
      }}
    >
      <div className="guest">
        <p className="purpose">
          자율 운영 중인 호텔에 예약과 방문을 추가해 객실 경쟁, 예약 충돌, 청소 지연을 확인하세요.
        </p>
        <div className="guestClock">
          <Clock3 />
          <strong>
            {day} {box.virtualNow.slice(11, 16)}
          </strong>
          {resume ? '입력 중 일시정지 · 제출하거나 닫으면 재생' : '수동 일시정지 유지'}
        </div>
        <fieldset disabled={busy} className="guestForm">
          <div className="criteria">
            <Dates
              arrival={arrival}
              departure={departure}
              count={people}
              change={(a, b, n) => dates([a, b, n])}
            />
            <button className="btn" onClick={() => dates([day, shift(day, 1), people])}>
              <CalendarDays />
              현재 날짜
            </button>
            {product.field}
          </div>
          {offer && <Estimate offer={offer} today={today} />}
          <div className="eventChips" role="group" aria-label="연계 이벤트">
            <strong>연계 이벤트</strong>
            {events.map(([key, title]) => (
              <button
                key={key}
                aria-pressed={selected.includes(key)}
                disabled={key === 'EARLY' && !earlyAllowed}
                title={key === 'EARLY' ? '입실일 09시부터 15시 전까지 가능' : title}
                onClick={() =>
                  choose(selected.includes(key) ? selected.filter((o) => o !== key) : [...selected, key])
                }
              >
                {selected.includes(key) && <Check />}
                {title}
              </button>
            ))}
          </div>
          <p className="hint">
            {selected.length
              ? [
                  '예약 시 ' + (selected.includes('EARLY') ? '09시' : '15시') + '부터 자동 입실',
                  selected.includes('EXTEND') && '1박 연장',
                  selected.includes('LATE') && '13시 퇴실 승인 요청',
                  selected.includes('OVERDUE') && '예정 시각 1시간 후 퇴실',
                  '추가 요금 별도 정산',
                ]
                  .filter(Boolean)
                  .join(' · ')
              : '선택한 이벤트는 객실과 청소 일정에 따라 처리됩니다. 얼리 체크인은 09시부터 15시 전까지 가능합니다.'}
          </p>
          <div className="extras">
            <label>
              투숙객명 · 선택
              <input
                placeholder="자동 지정 (가명만 입력)"
                maxLength={40}
                value={guestName}
                onChange={(e) => name(e.target.value)}
              />
            </label>
            <label>
              예약 메모 · 선택
              <input
                placeholder="요청 사항 (개인정보 제외)"
                maxLength={200}
                value={specialRequest}
                onChange={(e) => note(e.target.value)}
              />
            </label>
          </div>
          {reason && (
            <p className="bookingReason" role="alert">
              {reason}
            </p>
          )}
          <div className="guestSubmit">
            <span>1예약 1객실 · 자동 모의결제</span>
            <GuestAction className="btn" reason={walkReason} onClick={() => book(true)}>
              현장 방문
            </GuestAction>
            <GuestAction className="btn primary" reason={bookingReason} onClick={() => book(false)}>
              예약
            </GuestAction>
          </div>
        </fieldset>
        <section>
          <div className="sectionHead">
            <h2>
              내 예약 <small>{mine.value?.length ?? 0}</small>
            </h2>
            <Badge code="USER" />
          </div>
          {!mine.value ? (
            <Pending error={mine.error} />
          ) : !mine.value.length ? (
            <Empty />
          ) : (
            [...mine.value].reverse().map((r) => {
              const path = 'reservations/' + r.reservationNo + '/'
              const early = box.virtualNow < r.arrivalDate + 'T15:00'
              return (
                <div className="booking" key={r.reservationNo}>
                  <div>
                    <strong>
                      {r.reservationNo} · {label(r.product)}
                    </strong>{' '}
                    <Badge code={r.status} />
                    {r.overdue && <Badge code="OVERDUE" />}
                    <p>
                      {r.arrivalDate} ~ {time(r.dueAt)} · {r.guestCount}명 ·{' '}
                      {r.roomProvisional ? '호실 미확정' : r.roomNo + '호'}
                    </p>
                  </div>
                  <fieldset disabled={busy} className="row">
                    {r.status === 'CONFIRMED' && (
                      <>
                        <button
                          className="btn"
                          title="입실일 15시부터 가능"
                          disabled={early}
                          onClick={() => submit(path + 'check-in', '입실')}
                        >
                          입실
                        </button>
                        <button
                          className="btn"
                          title="입실일 09시부터 15시 전까지 가능"
                          disabled={!early || box.virtualNow < r.arrivalDate + 'T09:00'}
                          onClick={() => submit(path + 'check-in?early=true', '얼리 체크인')}
                        >
                          얼리 체크인
                        </button>
                        <button className="btn" onClick={() => open(r)}>
                          변경 / 취소
                        </button>
                      </>
                    )}
                    {r.status === 'CHECKED_IN' && (
                      <>
                        <button
                          className="btn"
                          title={
                            r.overdue ? '무단 퇴실 지연 중에는 연장할 수 없습니다' : '현재 객실에서 1박 연장'
                          }
                          disabled={r.overdue}
                          onClick={() =>
                            submit(path + 'extend', '1박 연장', { departure: shift(r.dueAt, 1) })
                          }
                        >
                          숙박 연장
                        </button>
                        <button
                          className="btn"
                          title={
                            r.overdue
                              ? '이미 퇴실 예정 시각이 지났습니다'
                              : r.dueAt.slice(11, 13) !== '11'
                                ? '이미 레이트 체크아웃이 적용됐습니다'
                                : '정규 퇴실 전 13시로 변경 신청'
                          }
                          disabled={r.overdue || r.dueAt.slice(11, 13) !== '11'}
                          onClick={() => submit(path + 'late-checkout', '레이트 체크아웃 승인', { hour: 13 })}
                        >
                          레이트 체크아웃
                        </button>
                        <button className="btn" onClick={() => submit(path + 'check-out', '퇴실')}>
                          퇴실
                        </button>
                      </>
                    )}
                    <a
                      className="btn"
                      href={'#trace/' + r.reservationNo}
                      onClick={(e) => {
                        if (guard.current) e.preventDefault()
                        else close()
                      }}
                    >
                      <Route />
                      프로세스 추적
                    </a>
                  </fieldset>
                </div>
              )
            })
          )}
        </section>
        {review && <Review r={review} close={() => open(undefined)} submit={submit} />}
      </div>
    </Modal>
  )
}
