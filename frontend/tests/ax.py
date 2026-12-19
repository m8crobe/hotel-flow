"""AX timing, navigation, frozen evidence and fallback on the keyless production build."""
import os
import re
from playwright.sync_api import expect, sync_playwright

url = os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173")
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH", "/usr/bin/chromium"))
    p = browser.new_page(viewport={"width":1440,"height":940})
    p.goto(url + "/#ax")
    expect(p.get_by_label("AI 모델")).to_be_visible()
    expect(p.locator(".connection")).to_contain_text("실시간 연결")
    expect(p.locator('nav a[href="#ax"], .tabs a[href="#ax"]')).to_have_count(0)
    expect(p.locator('nav a[href="#chat"]')).to_be_visible()
    expect(p.locator('nav a[href="#usage"]')).to_be_visible()
    button = lambda name: p.get_by_role("button", name=name, exact=True)
    first = None
    for i in range(4):
        p.locator(".ax-tabs button").nth(i).click()
        expect(p.locator(".ax-methods strong")).to_have_text(["측정 전", "측정 전"])
        with p.expect_response("**/operations/comparison?*") as response:
            button("기존 방식 체험").click()
        frame = response.value.json()
        stamp = (frame["seed"],frame["virtualAt"])
        first = first or stamp
        assert first == stamp
        expect(button("측정 완료")).to_be_disabled()
        p.locator(".ax-data .ax-info button").nth(1).click()
        expect(p.locator(".ax-data .ai-evidence")).to_be_visible()
        p.locator('nav a[href="#rooms"]').click()
        expect(p.locator(".ax-watch")).to_contain_text("메뉴 이동 1회 · 클릭 2회")
        button("측정 완료").click()
        expect(p.locator(".ax-methods")).to_contain_text("메뉴 이동 1회 · 클릭 2회")
        with p.expect_response("**/api/ai/chat") as response:
            button("AI 질의 방식 체험").click()
        answer = response.value.json()
        assert frame["sources"] == answer["sources"]
        assert answer["metadata"]["apiType"] == "FALLBACK"
        expect(p.locator(".ax-stats")).to_contain_text("추정 비용 $0.00")
        for elapsed in p.locator(".ax-methods strong").all_text_contents():
            assert re.fullmatch(r"[0-9.]+초", elapsed) and float(elapsed[:-1]) > 0
        button("일부 일치").click()
        expect(p.locator(".ax-verdict")).to_contain_text("사용자 평가 · 일부 일치")
        if i == 2 and os.getenv("AX_CAPTURE"):
            p.screenshot(path=os.environ["AX_CAPTURE"], full_page=True)
    p.locator(".ax-tabs button").first.click()
    expect(p.locator(".ax-verdict")).to_contain_text("사용자 평가 · 일부 일치")
    button("시계 재생").click()
    expect(button("AI 질의 방식 체험")).to_be_disabled()
    button("새 측정").click()
    expect(p.locator(".ax-methods strong")).to_have_text(["측정 전", "측정 전"])
    p.set_viewport_size({"width":390,"height":844})
    assert p.evaluate("document.documentElement.scrollWidth <= innerWidth")
    browser.close()
    print("AX four scenarios, matching evidence, timers, counts, verdicts, reset and narrow layout OK")
