"""Run on the default local test stack. Keep the automatic clock running."""
import os
from playwright.sync_api import expect, sync_playwright


with sync_playwright() as driver:
    browser = driver.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
    p = browser.new_page(viewport={"width": 1440, "height": 950})
    errors = []
    p.on("pageerror", lambda error: errors.append(str(error)))
    p.on("response", lambda r: errors.append(r.status) if r.status >= 400 else None)
    p.set_default_timeout(12000)
    p.goto(os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173") + "/#guest")
    p.locator(".live").wait_for()
    start = p.locator(".clock b").inner_text()

    def tab(name):
        p.locator('.tabs a[href="#' + name + '"]').click()

    def click(name):
        p.get_by_role("button", name=name, exact=True).first.click()

    def book():
        with p.expect_response(lambda r: r.url.endswith("/api/reservations") and r.request.method == "POST") as res:
            p.locator(".guest tbody .primary:enabled").first.click()
        assert res.value.ok
        return res.value.json()["reservationNo"]

    p.locator(".criteria select").select_option("3")
    expect(p.locator(".guest tbody")).to_contain_text("30,000원")
    p.locator(".criteria select").select_option("2")
    p.locator(".criteria input").last.fill("테스트 메모")
    first = book()
    click("입실(체크인)")
    click("퇴실(체크아웃)")
    expect(p.locator(".booking").first).to_contain_text("퇴실 완료")
    p.locator(".booking a").first.click()
    expect(p.locator(".timeline")).to_contain_text("청소 대기 등록")
    tab("cleaning")
    expect(p.locator("tbody")).to_contain_text(first)
    tab("guest")
    second = book()
    click("변경/취소(위약금 미리보기)")
    click("예약 변경")
    p.locator("dialog input").last.fill("2026-06-20")
    click("위약금 미리보기")
    click("변경 확정")
    expect(p.locator(".booking").first).to_contain_text("06.20")
    click("변경/취소(위약금 미리보기)")
    click("위약금 미리보기")
    click("취소 확정")
    expect(p.locator(".booking").first).to_contain_text("예약 취소")
    p.locator(".guest tbody tr button:nth-child(2):enabled").first.click()
    expect(p.locator(".booking").first).to_contain_text("투숙 중")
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
    expect(p.locator(".play")).to_have_attribute("title", "일시정지")
    expect(p.locator(".clock b")).not_to_have_text(start)
    assert not errors, errors
    print("Guest actions, trace, cleaning and all four reports OK with clock running")
    # A second real client secures the only presidential suite between search and submit.
    tab("guest")
    got = []

    def race(route):
        if route.request.method == "POST" and not got:
            headers = {**route.request.headers, "idempotency-key": "competing-reservation"}
            got.append(route.fetch(headers=headers).status)
        route.continue_()

    p.route("**/api/reservations", race)
    p.locator(".guest tbody tr").filter(has_text="프레지덴셜").locator(".primary").click()
    expect(p.locator(".toast")).to_contain_text("객실이 없습니다")
    assert got == [200] and errors == [409]
    expect(p.locator(".play")).to_have_attribute("title", "일시정지")
    tab("events")
    expect(p.locator("tbody")).to_contain_text("거절")
    print("Competing booking, HTTP 409 toast and live rejection OK")
    browser.close()
