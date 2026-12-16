package com.hotelflow;

import static com.hotelflow.Hotel.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.time.LocalTime;
import java.util.function.Function;

@RestController
@RequestMapping("/api/simulation")
@SecurityRequirement(name = "sandbox")
class SimulationController {
    private final CommandBus bus;
    private final CrisisService crises;
    private final VirtualGuestSimulator guests;
    private final SimulationEngine engine;
    private final SandboxService sessions;

    SimulationController(
            VirtualGuestSimulator guests,
            CommandBus bus,
            CrisisService crises,
            SimulationEngine engine,
            SandboxService sessions) {
        this.bus = bus;
        this.crises = crises;
        this.guests = guests;
        this.engine = engine;
        this.sessions = sessions;
    }

    private Sandbox run(
            Principal p, String key, String op, Object input, Function<Context, Sandbox> action) {
        return bus.execute(p.getName(), Actor.USER, key, op, null, input, Sandbox.class, action);
    }

    @PostMapping("/play")
    @Operation(summary = "마지막 배속으로 재생")
    Sandbox play(Principal p, @RequestHeader("Idempotency-Key") String key) {
        return run(p, key, "PLAY", null, c -> engine.mode(c, "RUNNING", null));
    }

    @PostMapping("/pause")
    @Operation(summary = "현재 시각까지 정산 후 일시정지")
    Sandbox pause(Principal p, @RequestHeader("Idempotency-Key") String key) {
        return run(p, key, "PAUSE", null, c -> engine.mode(c, "PAUSED", null));
    }

    record Speed(double speed) {}

    @PostMapping("/speed")
    @Operation(summary = "배속 변경 (0.5, 1, 2, 3). 1배속은 1초에 가상 20분. 일시정지 상태 유지")
    Sandbox speed(
            Principal p, @RequestHeader("Idempotency-Key") String key, @RequestBody Speed input) {
        return run(p, key, "SPEED", input, c -> engine.mode(c, null, input.speed()));
    }

    @PostMapping("/advance")
    @Operation(
            summary = "최대 7일 전진",
            description = "minutes(60,180,360 등) 또는 서울 가상 시각 target 중 하나만 전달합니다. 최대 5,000건입니다.")
    Sandbox advance(
            Principal p, @RequestHeader("Idempotency-Key") String key, @RequestBody Advance input) {
        return bus.execute(
                p.getName(),
                Actor.SYSTEM,
                key,
                "ADVANCE",
                null,
                input,
                Sandbox.class,
                c -> engine.jump(c, input, null, false));
    }

    @PostMapping("/next-event")
    @Operation(summary = "다음 사건 시각까지 동시 사건 모두 처리")
    Sandbox nextEvent(Principal p, @RequestHeader("Idempotency-Key") String key) {
        return run(p, key, "SIM_JUMP_NEXT", null, c -> engine.jump(c, null, null, true));
    }

    @PostMapping("/next-day")
    @Operation(summary = "다음 날 지정 시각으로 이동")
    Sandbox nextDay(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @RequestParam(defaultValue = "09:00") LocalTime time) {
        return run(p, key, "SIM_JUMP_DAY", time, c -> engine.jump(c, null, time, false));
    }

    @PostMapping("/presets/cleaning-bottleneck")
    @Operation(summary = "지연 퇴실과 청소 병목 예약을 생성합니다. 이틀 뒤 15시에 도착이 겹칩니다.")
    VirtualGuestSimulator.Preset bottleneck(
            Principal p, @RequestHeader("Idempotency-Key") String key) {
        return bus.execute(
                p.getName(),
                Actor.USER,
                key,
                "PRESET",
                null,
                null,
                VirtualGuestSimulator.Preset.class,
                guests::preset);
    }

    @PostMapping("/presets/{scenario}")
    @Operation(
            summary = "위기 상황 발생과 실제 영향 조회",
            description = "CLEANING은 이틀 뒤 15시까지 모든 사건을 처리합니다. FACILITY와 RUSH는 현재 시각에 발생합니다.")
    CrisisService.Result crisis(
            Principal p,
            @RequestHeader("Idempotency-Key") String key,
            @PathVariable CrisisService.Scenario scenario) {
        return bus.execute(
                p.getName(),
                Actor.USER,
                key,
                "CRISIS",
                null,
                scenario,
                CrisisService.Result.class,
                c -> crises.trigger(c, scenario));
    }

    @PostMapping("/reset")
    @Operation(summary = "호텔명을 유지하고 새 세션 발급. sameSeed=false이면 새 시드")
    @SandboxStart
    Session resetSimulation(Principal p, @RequestParam(defaultValue = "true") boolean sameSeed) {
        return sessions.restart(p.getName(), sameSeed);
    }
}
