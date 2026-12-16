package com.hotelflow;

import static com.hotelflow.Hotel.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.*;

import java.security.Principal;

@RestController
@RequestMapping("/api/sandboxes")
class SandboxController {
    private final SandboxService service;
    private final SandboxMapper boxes;

    SandboxController(SandboxService service, SandboxMapper boxes) {
        this.service = service;
        this.boxes = boxes;
    }

    @PostMapping
    @Operation(summary = "새 체험 시작", description = "가상 호텔명과 seed는 선택 사항이다. 응답 token은 재조회할 수 없다.")
    @SandboxStart
    Session create(@RequestBody(required = false) CreateSandbox input) {
        return service.create(input == null ? new CreateSandbox(null, null) : input);
    }

    @GetMapping("/current")
    @SecurityRequirement(name = "sandbox")
    @Operation(summary = "내 호텔과 현재 가상 시각")
    Sandbox current(Principal principal) {
        return Problem.found(boxes.get(principal.getName()));
    }

    @PostMapping("/current/reset")
    @SecurityRequirement(name = "sandbox")
    @Operation(
            summary = "현재 체험 초기화",
            description = "기존 토큰과 데이터를 폐기하고 기본 호텔명, 새 시드와 토큰을 발급합니다. Authorize에 새 토큰을 입력하세요.")
    @SandboxStart
    Session reset(Principal principal) {
        return service.reset(principal.getName());
    }

    @PatchMapping("/current")
    @SecurityRequirement(name = "sandbox")
    @Operation(summary = "가상 호텔명 변경")
    Sandbox rename(Principal principal, @RequestBody Rename input) {
        return service.rename(principal.getName(), input);
    }
}
