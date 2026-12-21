"""Compare the four views with a paused server, including partial and single periods."""
import os
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

url = os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173")
parts = urlsplit(url)
api = f"{parts.scheme}://{parts.netloc}/api"

with sync_playwright() as driver:
    browser = driver.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
    p = browser.new_page(viewport={"width": 1440, "height": 940})
    errors = []
    p.on("pageerror", lambda e: errors.append(str(e)))
    session = p.request.post(api + "/sandboxes", data={"seed": 18}).json()
    token = session["token"]
    headers = {"X-Sandbox-Token": token, "Idempotency-Key": "stats-pause"}
    assert p.request.post(api + "/simulation/pause", headers=headers).ok
    p.add_init_script("localStorage.setItem('sandbox_token','" + token + "')")
    p.goto(url + "#stats")
    rows = p.locator(".statsTable tbody tr")
    expect(rows).to_have_count(7)
    expect(p.locator(".openDay")).to_have_text("오늘 마감 전")
    expect(p.locator(".outlook li")).to_have_count(7)
    outlook = p.request.get(api + "/operations/forecast", headers=headers).json()
    for i, day in enumerate(outlook):
        expect(p.locator(".outlook li strong").nth(i)).to_have_text(f"{day['bookedKrw']:,}원")
    for name, key, periods in [
        ("월별", "MONTHLY", ["2026-05", "2026-06"]),
        ("분기별", "QUARTERLY", ["2026-Q2"]),
        ("연도별", "YEARLY", ["2026"]),
    ]:
        with p.expect_response(f"**/operations/statistics?granularity={key}&*") as response:
            p.get_by_role("button", name=name, exact=True).click()
        assert response.value.ok
        data = response.value.json()
        assert [r["period"] for r in data] == periods
        expect(rows).to_have_count(len(periods))
        expect(p.locator(".bars button")).to_have_count(3 * len(periods))
        for i, item in enumerate(data):
            fields = rows.nth(i).locator("td")
            expect(fields.first).to_have_text(item["period"])
            for j, field in enumerate(["revenue", "feeRevenue", "payments", "refunds", "netReceipts"], 2):
                expect(fields.nth(j)).to_have_text(f"{item[field]:,}원")
            for j, field in [(7, "reservations"), (8, "cancelled"), (10, "noShows")]:
                expect(fields.nth(j)).to_have_text(f"{item[field]:,}건")
        if len(periods) == 1:
            expect(p.locator(".ends.single")).to_have_count(3)
            p.locator(".bars button").first.click()
            expect(p.locator("dialog")).to_contain_text(periods[0])
            for field in ("adrKrw", "revParKrw"):
                expect(p.locator("dialog")).to_contain_text(f"{data[0][field]:,}원")
            p.keyboard.press("Escape")
    p.locator(".chartHead select").last.select_option(label="노쇼")
    expect(p.locator(".bars button").last).to_have_attribute("title", "2026 · 노쇼 " + str(data[0]["noShows"]) + "건")
    p.get_by_role("button", name="최근 365일").click()
    expect(rows).to_have_count(2)
    p.set_viewport_size({"width": 390, "height": 844})
    assert p.evaluate("document.body.scrollWidth <= innerWidth")
    p.get_by_role("button", name="일별", exact=True).click()
    expect(rows).to_have_count(7)
    assert not errors, errors
    print("All four statistics views, single periods, metric selection and narrow layout OK")
    browser.close()
