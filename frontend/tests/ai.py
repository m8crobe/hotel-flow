"""Run against a keyless stack. Provider/hostile response fixtures stay in browser memory."""
import os
import re

from playwright.sync_api import expect, sync_playwright

URL = os.getenv("HOTEL_UI_URL", "http://127.0.0.1:5173")


def real_session(p):
    p.goto(URL + "/#overview")
    expect(p.locator(".ai-dock")).to_have_count(1)
    expect(p.locator(".ai-dock .ai-path")).to_have_count(0)
    model = p.get_by_label("AI 모델")
    expect(p.locator(".ai-dock .ai-disclosure")).to_contain_text("기본 조회")
    expect(model.locator("option")).to_have_count(4)
    expect(model.locator("option")).to_have_text([
        "gemini-3.8-flash · 유료 API · 저렴",
        "gemini-4-hydrogen · 유료 API · 저렴",
        "gemini-3.1-pro-preview · 유료 API · 보통",
        "gemini-4-neon · 유료 API · 고가",
    ])
    model.select_option("gemini-4-neon")
    expect(model).to_have_value("gemini-4-neon")
    mode = p.get_by_label("AI 모드")
    mode.select_option("FREE_ONLY")
    expect(model).to_have_value("gemini-3.5-flash-lite")
    p.reload()
    expect(mode).to_have_value("FREE_ONLY")
    mode.select_option("AUTO_PAID_FIRST")
    expect(model).to_have_value("gemini-4-neon")
    model.select_option("gemini-3.1-pro-preview")
    expect(model).to_have_value("gemini-3.1-pro-preview")
    expect(model).to_be_enabled()
    p.locator(".ai-example").click()
    examples = p.locator("#ai-examples button")
    expect(examples).to_have_count(8)
    examples.first.click()
    expect(p.locator(".ai-answer")).to_contain_text("점유율")
    expect(p.locator(".ai-detail")).to_have_count(0)
    p.get_by_label("AI 질문").fill("작성 중")
    p.locator(".ai-fold").click()
    expect(p.locator(".ai-dock")).to_have_count(0)
    p.locator('nav a[href="#rooms"]').click()
    expect(p.locator(".ai-launch")).to_be_visible()
    expect(p.locator(".stockItem")).to_have_count(7)
    p.locator(".ai-launch").click()
    expect(p.get_by_label("AI 질문")).to_have_value("작성 중")
    expect(p.locator(".ai-answer")).to_have_count(1)
    p.locator(".ai-tools a").click()
    expect(p.locator(".ai-full")).to_be_visible()
    expect(model).to_have_value("gemini-3.1-pro-preview")
    assert p.locator(".ai-full").bounding_box()["width"] > 1050
    assert p.locator(".ai-feed article").bounding_box()["width"] <= 901
    assert p.locator(".ai-compose").bounding_box()["y"] > 745
    p.locator(".ai-back").click()
    expect(p).to_have_url(URL+"/#rooms")
    expect(p.locator(".ai-glass")).to_have_count(0)
    p.locator(".ai-star").click()
    for page in ("calendar", "trace", "reservations", "payments", "stats", "events"):
        p.locator('nav a[href="#'+page+'"]').click()
        expect(p.locator(".ai-glass")).to_be_visible()
    p.locator(".ai-tools a").click()
    expect(p.locator(".ai-dock")).to_have_count(0)
    expect(p.locator(".ai-full .ai-answer")).to_have_count(1)
    p.get_by_label("AI 모드").select_option("FALLBACK_SIMULATION")
    question = p.get_by_label("AI 질문")
    expect(question).to_be_enabled()
    expect(p.get_by_label("AI 모드")).to_have_value("FALLBACK_SIMULATION")
    question.fill("신라호텔 체크인 시간")
    expect(p.get_by_label("질문 보내기")).to_be_enabled()
    question.press("Enter")
    expect(p.locator(".ai-answer").last).to_contain_text("가상 호텔")
    expect(question).to_be_focused()
    expect(p.locator(".ai-disclosure")).to_have_count(0)
    p.reload()
    expect(p.locator(".ai-answer")).to_have_count(2)
    expect(p.get_by_label("AI 모드")).to_have_value("FALLBACK_SIMULATION")
    p.locator('nav a[href="#usage"]').click()
    expect(p.locator(".ai-usage")).to_contain_text("Google 실제 잔액은 이 화면에서 조회하지 않습니다.")
    expect(p.locator(".ai-table tbody tr").first).to_be_visible()
    p.locator(".ai-star").click()
    p.get_by_text("이전 대화 펼치기", exact=True).click()
    expect(p.locator(".ai-glass .ai-question")).to_have_count(2)
    p.get_by_label("답변 닫기").click()
    p.set_viewport_size({"width":390, "height":844})
    p.evaluate("window.scrollTo(0, document.body.scrollHeight)")
    assert p.locator(".ai-table").bounding_box()["y"] + p.locator(".ai-table").bounding_box()["height"] <= p.locator(".ai-compose").bounding_box()["y"]
    assert p.evaluate("document.documentElement.scrollWidth <= innerWidth")
    p.set_viewport_size({"width":1440,"height":900})
    p.get_by_role("button", name="처음부터 초기화").click()
    p.get_by_role("button", name="초기화 확인").click()
    expect(p.locator("h1")).to_have_text("운영 현황")
    p.locator('nav a[href="#chat"]').click()
    expect(p.locator(".ai-start")).to_be_visible()
    expect(p.locator(".ai-answer")).to_have_count(0)
    p.get_by_label("AI 모드").select_option("FALLBACK_SIMULATION")
    expect(p.get_by_label("AI 모드")).to_have_value("FALLBACK_SIMULATION")
    for index in range(8):
        p.locator(".ai-example").click()
        p.locator("#ai-examples button").nth(index).click()
        expect(p.locator(".ai-reply")).to_have_count(index+1)
        detail = p.locator(".ai-reply").last.locator(".ai-detail")
        if index in (3, 6):
            expect(detail.locator("summary")).to_have_text("상세 분석 보기")
            expect(detail.locator(".ai-sources")).not_to_be_visible()
            detail.locator("summary").click()
            detail.locator(".ai-sources button").first.click()
            expect(detail.locator(".ai-evidence")).to_contain_text("getOperationsSummary")
            detail.locator("summary").click()
            expect(detail.locator(".ai-evidence")).not_to_be_visible()
        else:
            expect(detail).to_have_count(0)
        expect(p.get_by_label("AI 질문")).to_be_enabled()
    expect(p.locator(".ai-reply").nth(4)).to_contain_text("예약 가능")
    for index, (q, answer) in enumerate([
        ("안녕", "안녕하세요"),
        ("고마워!", "매출"),
        ("너무별로야", "매출"),
        ("짜증", "매출"),
        ("내 호텔 이름이 뭐야", "호텔 플로우 서울"),
        ("내 호텔 몇 년 된 거야", "알 수 없습니다"),
        ("스탠다드 얼마야", re.compile(r"더블 [0-9,]+원.*트윈 [0-9,]+원")),
        ("스탠다드얼마야", re.compile(r"더블 [0-9,]+원.*트윈 [0-9,]+원")),
        ("현재 매출얼마야", re.compile(r"기준 (?:초기 가상 통계를 포함한 )?누적 객실 매출은 [0-9,]+원")),
        ("얼마냐고", re.compile(r"누적 객실 매출은 [0-9,]+원")),
        ("왜?", "박별 요금"),
        ("오늘 날씨 어때", "가상 호텔"),
        ("현재 매출 얼마야", "객실 매출"),
        ("이번 달은?", re.compile(r"이번 달 객실 매출은 -?[0-9,]+원")),
        ("아 참, 기하벡터 정의 알려줘", "가상 호텔"),
        ("최고좋은객실은 언제 비어?", "예약 가능일"),
        ("아니 상관없이 제일비싼거", "프레지덴셜 스위트"),
        ("청소완료된 객실은", "청소 완료"),
        ("고장난객실은", "시설 고장"),
        ("점유율이 뭐야", "투숙 중인 객실의 비율"),
        ("무슨 뜻이지", "100을 곱하면"),
        ("몇 시야", "가상 시각"),
        ("오늘매출얼마야", "오늘 객실 매출"),
        ("내일은", "아직 확정"),
        ("어제는", re.compile(r"객실 매출은 -?[0-9,]+원")),
        ("호텔이름", "호텔 플로우 서울"),
        ("진짜?", "호텔 플로우 서울"),
        ("위치는?", "등록되어 있지"),
        ("Ｒ９９９９９９의 예약 메모는?", "현재 호텔에서 해당 예약을 찾지 못했습니다"),
    ]):
        question.fill(q)
        question.press("Enter")
        expect(p.locator(".ai-reply")).to_have_count(9 + index)
        reply = p.locator(".ai-reply").last
        expect(reply.locator(".ai-answer")).to_contain_text(answer)
        expect(reply.locator(".ai-detail")).to_have_count(0)
        if index < 4:
            expect(reply.locator(".ai-by")).to_contain_text("기본 안내")
            expect(reply.locator(".ai-meta")).to_have_count(0)
        if "매출" in q or "스탠다드" in q:
            expect(reply.locator(".ai-by")).to_contain_text("실시간 조회")
            expect(reply.locator(".ai-meta")).to_contain_text("$0.00")
    question.fill("객실 현황 분석해 줘")
    question.press("Enter")
    expect(p.locator(".ai-reply").last.locator(".ai-detail summary")).to_have_text("상세 분석 보기")


def simulated_routes(p):
    # Real fallback JSON shape with synthetic provider metadata. No provider request is made.
    p.goto(URL + "/#chat")
    expect(p.locator(".ai-start")).to_be_visible()
    token = p.evaluate("localStorage.getItem('sandbox_token')")
    headers = {"X-Sandbox-Token":token}
    status = p.request.get(URL+"/api/ai/status",headers=headers).json()
    response = p.request.post(URL+"/api/ai/chat",headers=headers,data={"question":"운영 현황"}).json()
    status.update(effectiveRoute="PAID",restrictions={},budgetStatus="NORMAL",
                  pendingPaidModels=["gemini-unverified"])
    paid_model=status["preference"]["model"]
    turns=[]
    held=[]
    def handle(route):
        nonlocal paid_model
        req=route.request
        if req.url.endswith("ai-preference"):
            status["preference"].update(req.post_data_json)
            status["effectiveRoute"]="FREE" if status["preference"]["mode"]=="FREE_ONLY" else "PAID"
            if status["effectiveRoute"]=="FREE":
                status["preference"]["model"]="gemini-3.5-flash-lite"
            else:
                paid_model=req.post_data_json.get("model",paid_model)
                status["preference"]["model"]=paid_model
            status["effectiveModel"]=status["preference"]["model"]
        if req.url.endswith("/history"):
            return route.fulfill(json=turns)
        if req.url.endswith("/chat"):
            body=req.post_data_json
            assert "freeNoticeAcknowledged" not in body
            assert body["expectedPreference"]==status["preference"]
            meta=dict(response["metadata"],apiType=status["effectiveRoute"],model=status["effectiveModel"],requestId=str(len(turns)),reason="OK")
            if body["question"]=="모델 전환":
                meta.update(selectedModel=status["preference"]["model"],apiType="FREE",model="gemini-3.5-flash-lite",switchReason="HTTP_429")
            unsafe='**분석 완료** ![x](https://example.invalid/tracker) <img src="https://example.invalid/raw"> [unsafe](javascript:alert) [data](data:text/plain,test) [ok](https://example.invalid/ok)'
            answer=dict(response,metadata=meta,answer=unsafe)
            if body['question']=="잠시 기다리기":
                held.append((route,answer))
                return
            turns.append(dict(question=body['question'],response=answer))
            return route.fulfill(json=answer)
        route.fulfill(json=status)
    leaks=[]
    p.on("request",lambda r: leaks.append(True) if "example.invalid" in r.url else None)
    p.route("**/api/ai/**",handle)
    p.route("**/api/sandboxes/current/ai-preference",handle)
    status["preference"]["model"]="gemini-unverified"
    p.reload()
    model=p.get_by_label("AI 모델")
    expect(model).to_contain_text("모델을 다시 선택해 주세요")
    expect(model).not_to_contain_text("gemini-unverified")
    expect(model).not_to_contain_text("단가 확인 대기")
    expect(model).not_to_have_attribute("title", "gemini-unverified")
    p.get_by_label("AI 모델").select_option("gemini-4-neon")
    expect(p.get_by_label("AI 모델")).to_have_value("gemini-4-neon")
    paid_notice="개인정보나 기밀은 입력하지 마세요."
    expect(p.locator(".ai-full .ai-disclosure")).to_have_text(paid_notice)
    p.locator(".ai-start button").first.click()
    answer=p.locator(".ai-answer").first
    expect(answer.locator("strong")).to_have_text("분석 완료")
    expect(p.locator(".ai-reply .ai-meta")).to_contain_text("gemini-4-neon")
    expect(answer.locator("img")).to_have_count(0)
    expect(answer.locator("a")).to_have_count(1)
    expect(answer.locator("a")).to_have_attribute("rel","noopener noreferrer")
    expect(answer.locator("a")).to_have_attribute("href","https://example.invalid/ok")
    p.get_by_label("AI 모드").select_option("FREE_ONLY")
    expect(p.locator(".ai-full .ai-disclosure")).to_contain_text("무료 API 사용 중")
    expect(p.get_by_label("AI 모델").locator("option")).to_have_text(["gemini-3.5-flash-lite · 무료 API · 무료"])
    p.locator('nav a[href="#rooms"]').click()
    expect(p.locator(".ai-dock .ai-disclosure")).to_contain_text(status["freeNotice"])
    p.get_by_label("AI 모드").select_option("AUTO_PAID_FIRST")
    expect(p.locator(".ai-dock .ai-disclosure")).to_have_text(paid_notice)
    expect(p.get_by_label("AI 모델")).to_have_value("gemini-4-neon")
    expect(p.get_by_label("AI 모델").locator("option")).to_have_count(4)
    p.get_by_label("AI 모드").select_option("FREE_ONLY")
    expect(p.locator(".ai-dock .ai-disclosure")).to_contain_text(status["freeNotice"])
    expect(p.locator(".room")).to_have_count(25)
    p.locator(".ai-fold").click()
    expect(p.locator(".ai-disclosure")).to_have_count(0)
    p.locator(".ai-launch").click()
    for width in (390, 1120, 1440):
        p.set_viewport_size({"width":width, "height":844})
        p.evaluate("window.scrollTo(0, document.body.scrollHeight)")
        assert p.evaluate("document.documentElement.scrollWidth <= innerWidth")
        assert p.locator(".room").last.evaluate("e => e.getBoundingClientRect().bottom <= document.querySelector('.ai-compose').getBoundingClientRect().top")
        assert p.locator(".ai-options").evaluate("e => e.scrollWidth <= e.clientWidth+1")
    p.get_by_label("AI 질문").fill("청소 현황")
    expect(p.get_by_label("질문 보내기")).to_be_enabled()
    expect(p.locator(".ai-compose input[type=checkbox]")).to_have_count(0)
    p.get_by_label("질문 보내기").click()
    expect(p.locator(".ai-glass .ai-by")).to_contain_text("무료 API")
    question=p.get_by_label("AI 질문")
    expect(question).to_be_focused()
    question.fill("청소 완료된 객실 중 고장난 곳을 빼고 3층만 골라 줘")
    question.press("Enter")
    expect(p.locator(".ai-glass .ai-question")).to_contain_text("3층만 골라 줘")
    expect(question).to_be_focused()
    p.locator(".ai-tools a").click()
    expect(p.locator(".ai-answer")).to_have_count(3)
    # Keep the next draft through slow and failed responses, without stealing focus.
    for success in (True, False):
        question.fill("잠시 기다리기")
        with p.expect_request("**/api/ai/chat"):
            p.get_by_label("질문 보내기").click()
        expect(question).to_be_focused()
        question.fill("다음 질문")
        expect(p.get_by_label("질문 보내기")).to_be_disabled()
        question.press("Enter")
        expect(question).to_have_value("다음 질문")
        assert len(held)==1
        route,reply=held.pop()
        if success:
            reply["answer"]="등급이 높은 방을 찾으세요, 아니면 바로 들어갈 수 있는 방을 찾으세요?"
            turns.append(dict(question="잠시 기다리기",response=reply))
            route.fulfill(json=reply)
            expect(p.locator(".ai-answer")).to_have_count(4)
            expect(p.locator(".ai-answer").last).to_have_text(reply["answer"])
            expect(question).to_be_focused()
        else:
            back=p.locator(".ai-back")
            back.focus()
            route.fulfill(status=503,json={"message":"일시 오류"})
            expect(p.locator(".ai-warning")).to_be_visible()
            expect(back).to_be_focused()
        expect(p.get_by_label("질문 보내기")).to_be_enabled()
        expect(question).to_have_value("다음 질문")
    status["preference"].update(mode="AUTO_PAID_FIRST",model="gemini-4-neon")
    status.update(budgetStatus="BLOCKED",restrictions={"PAID":"BUDGET_LOCK"})
    p.reload()
    expect(p.get_by_label("AI 모델")).to_be_disabled()
    expect(p.locator(".modelReason")).to_contain_text("유료 예산 잠금")
    expect(p.locator(".ai-disclosure")).to_contain_text("무료 API로 전환되었습니다.")
    p.locator('nav a[href="#usage"]').click()
    expect(p.locator(".ai-usage .ai-stat").first).to_contain_text("gemini-3.5-flash-lite")
    expect(p.locator(".ai-usage")).not_to_contain_text("standard")
    p.locator(".ai-fold").click()
    p.goto(URL+"/#ax")
    expect(p.locator(".ax-methods .ai-warning")).to_contain_text("무료 Gemini")
    # The next request can be paid even when the last reply used the free model.
    status.update(effectiveRoute="PAID",effectiveModel="gemini-4-neon",budgetStatus="NORMAL",restrictions={})
    p.evaluate("window.dispatchEvent(new Event('focus'))")
    expect(p.locator(".ax-methods .ai-warning")).to_have_text(paid_notice)
    status.update(effectiveRoute="FREE",routingMode="FREE_FIRST",effectiveModel="gemini-3.5-flash-lite")
    p.evaluate("window.dispatchEvent(new Event('focus'))")
    expect(p.locator(".ax-methods .ai-warning")).to_have_text("무료 API 사용 중입니다. "+status["freeNotice"])
    status.update(effectiveRoute="PAID",routingMode="PAID_ONLY",effectiveModel="gemini-4-neon")
    p.evaluate("window.dispatchEvent(new Event('focus'))")
    expect(p.locator(".ax-methods .ai-warning")).to_have_text(paid_notice)
    p.locator(".ai-launch").click()
    expect(p.locator(".ai-dock .ai-disclosure")).to_have_text(paid_notice)
    p.locator('nav a[href="#rooms"]').click()
    room=p.locator(".room").filter(has_text="101호")
    room.click()
    p.get_by_role("dialog").get_by_label("닫기").click()
    expect(p.get_by_label("AI 선택 해제")).to_contain_text("호 참고")
    question.fill("여기는 어때?")
    with p.expect_request("**/api/ai/chat") as sent:
        question.press("Enter")
    assert sent.value.post_data_json["screen"]=={"page":"rooms","room":101}
    expect(p.get_by_label("AI 질문")).to_be_enabled()
    expect(p.locator(".ai-glass .ai-meta").last).to_contain_text("gemini-4-neon")
    p.get_by_label("AI 선택 해제").click()
    expect(p.locator(".ai-selection")).to_have_count(0)
    p.locator('nav a[href="#stats"]').click()
    expect(p.get_by_label("AI 선택 해제")).to_contain_text(" ~ ")
    status.update(routingMode="PAID_FIRST")
    question.fill("모델 전환")
    with p.expect_request("**/api/ai/chat") as sent:
        question.press("Enter")
    assert set(sent.value.post_data_json["screen"])=={"page","from","to"}
    expect(p.locator(".ai-glass .ai-meta").last).to_contain_text("gemini-4-neon 선택")
    expect(p.locator(".ai-glass .ai-meta").last).to_contain_text("공급자 요청 한도 초과")
    expect(p.locator(".ai-glass .ai-meta").last).to_contain_text("gemini-3.5-flash-lite")
    assert not leaks


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=os.getenv("CHROMIUM_PATH"))
        page=browser.new_page(viewport={"width":1440,"height":900})
        errors=[]
        page.on("pageerror",lambda _:errors.append(True))
        page.set_default_timeout(12000)
        real_session(page)
        page.close()
        mock_page=browser.new_page(viewport={"width":1440,"height":900})
        mock_page.on("pageerror",lambda _:errors.append(True))
        mock_page.set_default_timeout(12000)
        simulated_routes(mock_page)
        assert not errors
        print("4 paid + 1 free, automatic switch, full chat, collapse, reset, safe Markdown and mobile layout OK")
        browser.close()
