"""Run against a dedicated local Vite + Spring stack with the default simulation seed groups."""
import os
import uuid
from datetime import datetime, timedelta

from playwright.sync_api import expect, sync_playwright


def verify(page):
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.set_default_timeout(10000)
    # Interrupt a real streaming fetch once, then resume from its cursor.
    page.add_init_script("""(() => {
        const original = window.fetch;
        window.fetch = (url, init) => {
            if (new URL(url, location.href).pathname.endsWith('/events/stream')) {
                const cut = new AbortController();
                window.disconnectStream = () => cut.abort();
                window.resumeCursor = init.headers['Last-Event-ID'];
                init = {...init, signal: AbortSignal.any([init.signal, cut.signal])};
            }
            return original(url, init);
        };
    })()""")
    page.goto(os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173"))
    page.locator(".live").wait_for()
    expect(page.locator("dialog")).to_have_count(0)

    def token():
        return page.evaluate("localStorage.getItem('sandbox_token')")

    def control(title):
        page.locator(f'button[title="{title}"]').click()

    def tab(name):
        page.locator(f'.tabs a[href="#{name}"]').click()

    def command(path, data=None):
        # Simulate an independent API client. The browser must refresh through SSE.
        response = page.request.post(
            page.evaluate("location.origin") + "/api/" + path,
            headers={"X-Sandbox-Token": token(), "Idempotency-Key": str(uuid.uuid4())},
            data=data,
        )
        assert response.ok, (path, response.status)
        return response.json()

    original = token()
    assert original
    clock = page.locator(".clock b")
    before = clock.inner_text()
    expect(clock).not_to_have_text(before)
    control("일시정지")
    page.locator(".feed button").first.wait_for()
    page.evaluate("window.disconnectStream()")
    expect(page.locator(".connection")).to_have_text("재연결 중")
    command("operations/rooms/103/facility?broken=true")
    page.locator(".live").wait_for()
    assert page.evaluate("Boolean(window.resumeCursor)")
    expect(page.locator("#alerts")).to_contain_text("103호")
    tab("rooms")
    search = page.get_by_placeholder("객실 번호 · 상품")
    search.fill("104")
    control("운영 경보")
    bubble = page.locator("#alert-bubble")
    expect(bubble).to_be_visible()
    expect(bubble).to_contain_text("103호")
    expect(bubble).to_contain_text("시설 고장")
    expect(search).to_have_value("104")
    command("operations/rooms/103/facility?broken=false")
    expect(bubble).not_to_contain_text("103호")
    page.keyboard.press("Escape")
    expect(bubble).to_be_hidden()
    expect(search).to_have_value("104")
    search.fill("")
    control("운영 경보")
    bubble.get_by_text("운영 경보 전체 보기").click()
    expect(bubble).to_be_hidden()
    expect(page.locator("#alerts")).to_be_in_viewport()
    expect(page.locator("#alerts")).not_to_contain_text("103호")
    print("SSE Last-Event-ID reconnect and missed event recovery OK")
    control("호텔명 편집")
    page.get_by_label("호텔명", exact=True).fill("한강 스테이")
    page.get_by_label("저장", exact=True).click()
    expect(page.locator(".hotel")).to_contain_text("한강 스테이")
    for speed in [0.5, 1, 3, 2]:
        option = page.get_by_role("button", name=str(speed) + "x", exact=True)
        option.click()
        expect(option).to_have_attribute("aria-pressed", "true")
    clock_format = "%Y.%m.%d %H:%M:%S"
    for hours in [6, 12, 24]:
        before = datetime.strptime(clock.inner_text(), clock_format)
        with page.expect_response("**/api/simulation/advance") as result:
            page.get_by_text("+" + str(hours) + "h", exact=True).click()
        assert result.value.ok
        assert result.value.request.post_data_json == {"minutes": hours * 60}
        expect(clock).to_have_text((before + timedelta(hours=hours)).strftime(clock_format))
    control("다음 날 09시")
    expect(clock).to_contain_text("09:00:00")
    control("다음 이벤트")
    expect(clock).not_to_contain_text("09:00:00")
    page.reload()
    expect(page.locator(".hotel")).to_contain_text("한강 스테이")
    expect(page.locator(".play")).to_have_attribute("title", "재생")
    expect(page.locator('.seg [aria-pressed=true]')).to_have_text("2x")
    assert token() == original
    print("Session restoration and clock controls OK")

    page.locator("#alerts tbody tr").first.click()
    page.keyboard.press("Escape")
    tab("rooms")
    expect(page.locator(".room")).to_have_count(25)
    page.get_by_placeholder("객실 번호 · 상품").fill("104")
    expect(page.locator(".room")).to_have_count(1)
    command("operations/rooms/104/facility?broken=false")
    expect(page.locator(".room")).to_contain_text("판매 중")
    page.locator(".room").click()
    expect(page.locator("dialog")).to_contain_text("104호")
    page.keyboard.press("Escape")
    page.get_by_placeholder("객실 번호 · 상품").clear()
    page.get_by_text("목록", exact=True).click()
    page.locator("th button").first.click()
    expect(page.locator("tbody tr")).to_have_count(25)
    print("SSE refresh, filter, sort and room details OK")

    tab("calendar")
    page.locator(".lane button").first.click()
    page.locator("dialog a").click()
    page.locator(".timeline button").first.click()
    expect(page.locator("dialog")).to_contain_text("변경 후")
    page.keyboard.press("Escape")
    page.get_by_placeholder("예약번호 예) R000001").fill("1")
    page.get_by_role("button", name="조회", exact=True).click()
    expect(page.locator(".timeline")).to_contain_text("청소 완료")
    page.get_by_label("전체 주체").select_option("VIRTUAL_STAFF")
    expect(page.locator(".timeline")).not_to_contain_text("VIRTUAL_GUEST")
    print("Calendar and process timeline OK")

    control("처음부터 초기화")
    page.get_by_text("취소", exact=True).click()
    assert token() == original
    control("처음부터 초기화")
    page.get_by_text("초기화 확인", exact=True).click()
    expect(page.locator(".hotel")).to_contain_text("호텔 플로우 서울")
    assert token() != original
    control("일시정지")
    expect(page.locator('.tabs a[href="#guest"], a[href="#cleaning"]')).to_have_count(0)
    expect(page.locator('.controls .seg [aria-pressed=true]')).to_have_text("1x")
    control("지정 시각 이동")
    page.locator("input[type=datetime-local]").fill("2026-06-18T19:00")
    page.locator("dialog button.primary").click()
    expect(clock).to_contain_text("06.18 19:00")
    tab("overview")
    for title, key in [("현장 방문 러시", "RUSH"), ("시설 고장", "FACILITY"), ("청소 병목", "CLEANING")]:
        page.locator(".scenario").click()
        with page.expect_response("**/simulation/presets/" + key, timeout=30000) as result:
            page.locator("#crisis-menu button").filter(has_text=title).click()
        assert result.value.ok, result.value.status
        items = result.value.json()["affected"]
        toast = page.locator(".toast")
        expect(toast).to_contain_text(f"예약 {len(items)}건")
        for row in items:
            expect(toast).to_contain_text(f"{row['roomNo']}호 {row['reservationNo']}")
        if key == "FACILITY":
            expect(page.locator("#alerts")).to_contain_text(str(items[0]["roomNo"]) + "호")
    expect(clock).to_contain_text("06.20 15:00")
    expect(page.locator(".metrics")).to_contain_text("청소 진행 2실")
    expect(page.locator(".metrics > div").filter(has_text="청소 대기").locator("strong")).not_to_have_text("0실")
    expect(page.locator(".metrics > div").filter(has_text="무단 지연").locator("strong")).not_to_have_text("0건")
    tab("rooms")
    expect(page.locator(".content")).to_contain_text("청소 중")
    tab("events")
    expect(page.locator("tbody")).to_contain_text("퇴실 지연과 청소 병목")
    print("Reset, all three crisis presets, real reservation impacts, alerts and cleaning KPIs OK")

    # An unavailable session lookup (or a generic proxy 401) must never replace the hotel.
    saved = token()
    for status in (503, 401):
        page.route("**/api/sandboxes/current", lambda route: route.fulfill(
            status=status, json={"message": "일시적인 연결 오류"}), times=1)
        page.reload()
        reconnect = page.get_by_role("button", name="다시 연결")
        expect(reconnect).to_be_visible()
        assert token() == saved
        reconnect.click()
        page.locator(".live").wait_for()
        assert token() == saved
        expect(clock).to_contain_text("06.20 15:00")
    print("Transient 503 and unrelated 401 preserve the paused hotel and token OK")

    page.evaluate("localStorage.setItem('sandbox_token','expired-test')")
    page.reload()
    page.locator(".live").wait_for()
    assert token() not in ("expired-test", original, None)
    for width in [390, 1280, 1440]:
        page.set_viewport_size({"width": width, "height": 850})
        control("운영 경보")
        bubble_rect = bubble.bounding_box()
        assert 0 <= bubble_rect["x"] and bubble_rect["x"] + bubble_rect["width"] <= width
        page.locator(".connection").click()
        expect(bubble).to_be_hidden()
        for name in ["overview", "rooms", "calendar", "trace"]:
            tab(name)
            page.locator(".content section").first.wait_for()
            assert page.evaluate("document.body.scrollWidth <= innerWidth"), (name, width)
    assert not errors, errors
    print("Invalid token replacement and responsive layouts OK")


if __name__ == "__main__":
    with sync_playwright() as driver:
        browser = driver.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
        try:
            verify(browser.new_page(viewport={"width": 1440, "height": 950}))
        finally:
            browser.close()
