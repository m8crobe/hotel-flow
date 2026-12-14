import { useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import './style.css'

const messages = {
  checking: '연결 확인 중…',
  up: 'API와 데이터베이스가 연결되었습니다.',
  down: '연결할 수 없습니다. 서버와 DB 상태를 확인하세요.',
}

function App() {
  const [status, setStatus] = useState<keyof typeof messages>('checking')

  useEffect(() => {
    if (status !== 'checking') return

    async function check() {
      try {
        const response = await fetch('/api/health', {
          cache: 'no-store',
          signal: AbortSignal.timeout(8000),
        })
        setStatus(response.ok && (await response.json()).status === 'UP' ? 'up' : 'down')
      } catch {
        setStatus('down')
      }
    }
    void check()
  }, [status])

  return (
    <main>
      <header><span aria-hidden="true">✦</span> HotelFlow AX</header>
      <section>
        <img src="/hotel.svg" alt="" />
        <div className="content">
          <small>PHASE 0 &nbsp; / &nbsp; SYSTEM CHECK</small>
          <h1>호텔 플로우 서울</h1>
          <p role="status" className={status}>{messages[status]}</p>
          <button disabled={status === 'checking'} onClick={() => setStatus('checking')}>
            <span aria-hidden="true">↻</span> 연결 다시 확인
          </button>
        </div>
      </section>
    </main>
  )
}

createRoot(document.getElementById('root')!).render(<App />)
