import { useState, useRef } from 'react'
import { BedDouble, CalendarDays, Route } from 'lucide-react'
import { api, ApiError, shift, time, useWorkspace, useData, useFilter, type Stay } from './api'
import { Modal, Badge, Facts, Pending, Empty, label } from './ui'
type Offer = {
  product: { code: string; name: string; standardOccupancy: number; maxOccupancy: number }
  available: number
  readyNow: number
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
const products = ['STD-D', 'STD-T', 'DLX-D', 'DLX-T', 'DLX-F', 'STE-K', 'STE-F']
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
        입실일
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
        퇴실일
        <input
          type="date"
          min={shift(arrival, 1)}
          value={departure}
          onChange={(e) => change(arrival, e.target.value, count)}
        />
      </label>
      <label>
        총 투숙 인원
        <select value={count} onChange={(e) => change(arrival, departure, e.target.value)}>
          {[1, 2, 3, 4].map((n) => (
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
  const [edit, mode] = useState(false),
    [product, pick] = useState(r.product)
  const [[arrival, departure, n], dates] = useState([
    r.arrivalDate,
    r.dueAt.slice(0, 10),
    String(r.guestCount),
  ])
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
            <label>
              상품
              <select value={product} onChange={(e) => pick(e.target.value)}>
                {products.map((p) => (
                  <option key={p} value={p}>
                    {label(p)}
                  </option>
                ))}
              </select>
            </label>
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
            disabled={edit && (arrival < day || departure <= arrival)}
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
export function Guest() {
  const { token, day, box, tell, refresh, expire } = useWorkspace()
  const [a, start] = useFilter('arrival'),
    [b, end] = useFilter('departure'),
    [n, count] = useFilter('people')
  const arrival = a || day,
    departure = b || shift(arrival, 1),
    people = n || '2'
  const [guestName, name] = useState(''),
    [specialRequest, note] = useState(''),
    [review, open] = useState<Booking>(),
    [busy, set] = useState(false)
  const guard = useRef(false)
  const valid = arrival >= day && departure > arrival
  const list = useData<Offer[]>(
    valid
      ? 'rooms/availability?arrival=' + arrival + '&departure=' + departure + '&guestCount=' + people
      : '',
  )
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
      guard.current = false
      set(false)
    }
  }
  const book = (product: string, walk = false) =>
    submit(walk ? 'walk-ins' : 'reservations', walk ? '현장 입실 및 모의결제' : '예약 및 모의결제', {
      product,
      arrival,
      departure,
      guestCount: Number(people),
      guestName: guestName.trim() || null,
      specialRequest: specialRequest.trim() || null,
    })
  return (
    <div className="guest">
      <p className="purpose">
        자율 운영 중인 호텔 시뮬레이션에 실시간으로 외부 이벤트를 발생시켜 자원 경쟁·예약 충돌·청소
        병목을 확인하는 인터페이스
      </p>
      <section>
        <div className="sectionHead">
          <h2>
            <BedDouble />
            객실 상품
          </h2>
          <button
            className="btn"
            onClick={() => {
              start('')
              end('')
            }}
          >
            <CalendarDays />
            오늘부터 1박
          </button>
        </div>
        <div className="criteria">
          <Dates
            arrival={arrival}
            departure={departure}
            count={people}
            change={(x, y, z) => {
              if (x !== arrival || y !== departure) {
                start(x)
                end(y)
              }
              count(z)
            }}
          />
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
              maxLength={500}
              value={specialRequest}
              onChange={(e) => note(e.target.value)}
            />
          </label>
        </div>
        {!valid ? (
          <p className="foot">오늘 이후의 입실일과 이후 퇴실일을 선택하세요.</p>
        ) : !list.value ? (
          <Pending error={list.error} />
        ) : (
          <div className="scroll">
            <table>
              <thead>
                <tr>
                  {[
                    '상품',
                    '기준 / 최대',
                    '잔여 · 즉시',
                    '주말 / 시즌',
                    '엑스트라 베드',
                    '총액',
                    '이벤트 발생',
                  ].map((t) => (
                    <th key={t}>{t}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {list.value.map(({ product: p, quote: q, available, readyNow }) => {
                  const total = (field: 'basePrice' | 'extraBedFee' | 'weekendCharge') =>
                    q.nights.reduce((s, d) => s + d[field], 0)
                  const bed = total('extraBedFee'),
                    weekend = total('weekendCharge')
                  return (
                    <tr key={p.code}>
                      <td>
                        <b>{p.name}</b>
                      </td>
                      <td>
                        {p.standardOccupancy} / {p.maxOccupancy}명
                      </td>
                      <td>
                        {available}실 · {arrival === day ? readyNow + '실' : '—'}
                      </td>
                      <td>
                        {money(weekend)} / {money(q.total - total('basePrice') - bed - weekend)}
                      </td>
                      <td>{money(bed)}</td>
                      <td>
                        <b>{money(q.total)}</b>
                      </td>
                      <td>
                        <div className="row">
                          <button
                            className="btn primary"
                            disabled={busy || !available}
                            onClick={() => book(p.code)}
                          >
                            예약 확정(자동 모의결제)
                          </button>
                          <button
                            className="btn"
                            disabled={busy || arrival !== day || !readyNow}
                            onClick={() => book(p.code, true)}
                          >
                            현장방문 즉시입실(Walk-in)
                          </button>
                        </div>
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        )}
        <p className="foot">
          전체 숙박 기간 기준 · 현장방문은 오늘 입실 가능한 객실만 선택할 수 있습니다.
        </p>
      </section>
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
                        disabled={early}
                        onClick={() => submit(path + 'check-in', '입실')}
                      >
                        입실(체크인)
                      </button>
                      <button
                        className="btn"
                        disabled={!early || box.virtualNow < r.arrivalDate + 'T09:00'}
                        onClick={() => submit(path + 'check-in?early=true', '얼리 체크인')}
                      >
                        얼리 체크인
                      </button>
                      <button className="btn" onClick={() => open(r)}>
                        변경/취소(위약금 미리보기)
                      </button>
                    </>
                  )}
                  {r.status === 'CHECKED_IN' && (
                    <>
                      <button
                        className="btn"
                        disabled={r.overdue}
                        onClick={() =>
                          submit(path + 'extend', '1박 연장', { departure: shift(r.dueAt, 1) })
                        }
                      >
                        숙박 연장 (+1박)
                      </button>
                      <button
                        className="btn"
                        disabled={r.overdue || r.dueAt.slice(11, 13) !== '11'}
                        onClick={() =>
                          submit(path + 'late-checkout', '레이트 체크아웃 승인', { hour: 13 })
                        }
                      >
                        레이트 체크아웃 (13시)
                      </button>
                      <button className="btn" onClick={() => submit(path + 'check-out', '퇴실')}>
                        퇴실(체크아웃)
                      </button>
                    </>
                  )}
                  <a className="btn" href={'#trace/' + r.reservationNo}>
                    <Route />
                    내부 처리 과정 보기
                  </a>
                </fieldset>
              </div>
            )
          })
        )}
      </section>
      {review && <Review r={review} close={() => open(undefined)} submit={submit} />}
    </div>
  )
}
