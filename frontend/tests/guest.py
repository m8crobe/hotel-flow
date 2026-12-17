"""Exercise the customer dialog against a real local Vite/Spring stack."""
import os
from datetime import date, timedelta

from playwright.sync_api import expect, sync_playwright


with sync_playwright() as driver:
    browser = driver.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
    p = browser.new_page(viewport={"width": 1440, "height": 950})
    errors = []
    p.on("pageerror", lambda error: errors.append(str(error)))
    p.on("response", lambda r: errors.append(r.status) if r.status >= 400 else None)
    p.set_default_timeout(15000)
    p.goto(os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173") + "/#rooms")
    p.locator(".live").wait_for()
    play = p.locator(".play")
    people = p.get_by_label("투숙 인원", exact=True).first
    product = p.get_by_label("객실 종류", exact=True).first
    walk = p.get_by_role("button", name="현장 방문", exact=True)
    reserve = p.get_by_role("button", name="예약", exact=True)
    arrival = p.locator(".criteria input").first
    departure = p.locator(".criteria input").last

    def tab(name):
        p.locator('.tabs a[href="#' + name + '"]').click()

    def click(name):
        p.get_by_role("button", name=name, exact=True).first.click()

    def guest():
        p.locator('nav a[href="#guest"]').click()
        p.locator(".estimate").wait_for()
        expect(play).to_have_attribute("title", "재생")

    def action(name, running=True):
        click(name)
        expect(p.locator(".guest")).to_have_count(0)
        expect(play).to_have_attribute("title", "일시정지" if running else "재생")

    def book():
        with p.expect_response(lambda r: r.url.endswith("/api/reservations") and r.request.method == "POST") as res:
            action("예약")
        assert res.value.ok
        return res.value.json()["reservationNo"]

    guest()
    assert p.url.endswith("#rooms")
    start = p.locator(".clock b").inner_text()
    today = date.fromisoformat(arrival.input_value())
    tomorrow = (today + timedelta(days=1)).isoformat()
    expect(departure).to_have_value(tomorrow)
    expect(people).to_have_value("2")
    expect(product.locator("option")).to_have_count(7)
    people.select_option("3")
    expect(product).to_have_value("STD-D")
    expect(p.locator(".estimate")).to_contain_text("엑스트라 베드 30,000원")
    expect(product.locator('option[value="STD-T"]')).to_have_js_property("disabled", True)
    people.select_option("4")
    double = product.locator('option[value="STD-D"]')
    expect(double).to_have_js_property("disabled", True)
    expect(double).to_contain_text("최대 3인 초과")
    expect(product).not_to_have_value("STD-D")
    people.select_option("5")
    expect(p.locator(".guest [role=alert]")).to_have_text(
        "단일 객실 최대 수용 인원을 초과합니다. 객실을 나누어 각각 예약해 주세요."
    )
    expect(reserve).to_be_disabled()
    expect(walk).to_be_disabled()
    reserve.hover()
    expect(p.get_by_role("tooltip")).to_contain_text("최대 수용 인원")
    expect(product.locator("option:enabled")).to_have_count(0)
    p.set_viewport_size({"width": 390, "height": 844})
    assert p.locator("dialog").evaluate("d => d.scrollWidth <= d.clientWidth")
    p.set_viewport_size({"width": 1440, "height": 950})
    people.select_option("2")
    arrival.fill(tomorrow)
    expect(walk).to_be_disabled()
    expect(reserve).to_be_enabled()
    expect(p.locator(".bookingReason")).to_contain_text("가상 오늘")
    departure.fill(tomorrow)
    expect(reserve).to_be_disabled()
    expect(walk).to_be_disabled()
    expect(p.locator(".bookingReason")).to_contain_text("체크아웃 날짜")
    click("현재 날짜")
    expect(arrival).to_have_value(today.isoformat())
    expect(departure).to_have_value(tomorrow)
    expect(walk).to_be_enabled()
    expect(p.locator(".clock b")).to_have_text(start)
    p.keyboard.press("Escape")
    expect(play).to_have_attribute("title", "일시정지")
    expect(p.locator(".clock b")).not_to_have_text(start)
    assert p.url.endswith("#rooms")
    print("Capacity, disabled options, mobile, dates and automatic pause/resume OK")

    guest()
    p.locator(".extras input").last.fill("테스트 메모")
    first = book()
    guest()
    action("입실")
    guest()
    action("퇴실")
    guest()
    expect(p.locator(".booking").first).to_contain_text("퇴실 완료")
    p.locator(".booking a").first.click()
    expect(p.locator(".timeline")).to_contain_text("청소 대기 등록")
    assert p.url.endswith("#trace/" + first)
    guest()
    second = book()
    guest()
    click("변경 / 취소")
    click("예약 변경")
    changed = (today + timedelta(days=2)).isoformat()
    p.locator(".review input").last.fill(changed)
    click("위약금 미리보기")
    action("변경 확정")
    guest()
    expect(p.locator(".booking").first).to_contain_text(changed[5:].replace("-", "."))
    click("변경 / 취소")
    click("위약금 미리보기")
    action("취소 확정")
    guest()
    expect(p.locator(".booking").first).to_contain_text("예약 취소")
    action("현장 방문")
    guest()
    expect(p.locator(".booking").first).to_contain_text("투숙 중")
    click("닫기")
    expect(play).to_have_attribute("title", "일시정지")
    tab("reservations")
    click("실제 사용자")
    expect(p.locator("tbody")).to_contain_text("현장방문")
    expect(p.locator("tbody")).to_contain_text("사전예약")
    tab("payments")
    p.locator(".find input").fill(second)
    expect(p.locator("tbody")).to_contain_text("위약금")
    expect(p.locator("tbody")).to_contain_text("환불")
    tab("stats")
    click("최근 14일")
    expect(p.locator("tbody tr")).to_have_count(14)
    tab("events")
    click("실제 사용자")
    expect(p.locator("tbody")).to_contain_text(second)
    expect(p.locator("tbody")).to_contain_text("체크아웃")
    expect(p.locator("tbody")).not_to_contain_text("테스트 메모")
    assert not errors, errors
    print("Guest actions, cancellation, trace, cleaning and all four reports OK")

    # Compete for the single presidential suite between search and submit.
    guest()
    got = []

    def race(route):
        if route.request.method == "POST" and not got:
            headers = {**route.request.headers, "idempotency-key": "competing-reservation"}
            got.append(route.fetch(headers=headers).status)
        route.continue_()

    p.route("**/api/reservations", race)
    product.select_option("STE-F")
    arrival.fill((today + timedelta(days=30)).isoformat())
    action("예약")
    expect(p.locator(".toast")).to_contain_text("객실이 없습니다")
    assert got == [200] and errors == [409]
    expect(p.locator("tbody")).to_contain_text("거절")
    print("Competing booking, HTTP 409 toast, resumed clock and SSE rejection OK")

    play.click()
    expect(play).to_have_attribute("title", "재생")
    guest()
    p.keyboard.press("Escape")
    expect(play).to_have_attribute("title", "재생")
    guest()
    arrival.fill((today + timedelta(days=15)).isoformat())
    for choice in ["얼리 체크인", "숙박 연장", "레이트 체크아웃", "무단 퇴실 지연"]:
        p.locator(".eventChips").get_by_text(choice, exact=True).click()
    with p.expect_response("**/api/reservations?events=*") as plan:
        action("예약", False)
    assert plan.value.ok
    expect(p.locator("tbody")).to_contain_text("고객 이벤트 신청")
    assert errors == [409], errors
    print("Explicit linked actions and preservation of manual pause OK")
    # A fresh, paused sandbox isolates sell-out and dirty-room conditions from random demand.
    origin = p.evaluate("location.origin")
    new_token = p.request.post(origin + "/api/sandboxes", data={"seed": 12}).json()["token"]
    def command(path, key, data=None):
        result = p.request.post(origin + "/api/" + path, data=data, headers={
            "X-Sandbox-Token": new_token, "Idempotency-Key": key})
        assert result.ok, (path, result.status)
        return result.json()

    now = command("simulation/pause", "pause")["virtualNow"][:10]
    end = (date.fromisoformat(now) + timedelta(days=1)).isoformat()
    request = {"product": "STD-D", "arrival": now, "departure": end, "guestCount": 2}
    def inventory():
        result = p.request.get(origin + "/api/rooms/availability",
            params={"arrival": now, "departure": end, "guestCount": 2},
            headers={"X-Sandbox-Token": new_token})
        return next(x for x in result.json() if x["product"]["code"] == "STD-D")

    ready = inventory()["readyNow"]
    assert ready > 0
    for i in range(ready):
        no = command("walk-ins", f"visit-{i}", request)["reservationNo"]
        command(f"reservations/{no}/check-out", f"leave-{i}")
    remaining = inventory()["available"]
    assert remaining > 0 and inventory()["readyNow"] == 0
    p.evaluate("token => localStorage.setItem('sandbox_token', token)", new_token)
    p.reload()
    guest()
    expect(product).to_have_value("STD-D")
    expect(reserve).to_be_enabled()
    expect(walk).to_be_disabled()
    expect(p.locator(".bookingReason")).to_contain_text("청소 완료 공실 없음")
    walk.hover()
    expect(p.get_by_role("tooltip")).to_contain_text("청소 완료 공실 없음")
    p.keyboard.press("Escape")
    for i in range(remaining):
        command("reservations", f"sold-{i}", request)
    guest()
    expect(product).to_have_value("STD-T")
    expect(reserve).to_be_enabled()
    product.select_option("STD-D")
    expect(reserve).to_be_disabled()
    reason = f"동일 객실 상품에 물리 공실 {inventory()['vacant']}실이 있으나, 기존 예약(미입실 보장/입실 예정) 수량 확보로 추가 판매가 불가합니다."
    expect(p.locator(".bookingReason")).to_have_text(reason)
    reserve.hover()
    expect(p.get_by_role("tooltip")).to_have_text(reason)
    p.mouse.move(1,1)
    expect(p.get_by_role("tooltip")).to_have_count(0)
    p.locator(".guestAction").first.focus()
    p.keyboard.press("Tab")
    expect(p.locator(".guestAction").last).to_be_focused()
    expect(p.get_by_role("tooltip")).to_have_text(reason)
    print("Same-day booking, dirty-room walk-in refusal, initial selection and sold-out reason OK")
    # Saturate a clean product without requesting any specific room.
    new_token = p.request.post(origin + "/api/sandboxes", data={"seed": 12}).json()["token"]
    now = command("simulation/pause", "pause")["virtualNow"][:10]
    end = (date.fromisoformat(now) + timedelta(days=1)).isoformat()
    request.update(arrival=now, departure=end)
    ready = inventory()["readyNow"]
    assert ready > 0
    for i in range(inventory()["available"]):
        command("reservations", f"hold-{i}", request)
    p.evaluate("token => localStorage.setItem('sandbox_token', token)", new_token)
    p.goto(origin + "/#rooms")
    p.reload()
    stock = p.locator(".stockItem").filter(has_text="스탠다드 더블")
    expect(stock).to_contain_text("즉시 판매 가능0실")
    expect(stock.locator("dd").nth(1)).to_have_text(f"{inventory()['unassignedHolds']}건")
    held = p.locator(".room").filter(has_text="스탠다드 더블").filter(has_text="상품 재고 확보 중")
    expect(held.first).to_be_visible()
    expect(held.first).not_to_contain_text("호실 배정됨")
    held.first.click()
    expect(p.locator("dialog")).to_contain_text("이 호실이 지정 배정된 것은 아니며")
    p.keyboard.press("Escape")
    print("Product stock holds separated from room assignments OK")
    browser.close()
