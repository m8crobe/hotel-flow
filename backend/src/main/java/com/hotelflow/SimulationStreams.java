package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.security.Principal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

@RestController
@SecurityRequirement(name = "sandbox")
class SimulationStreams {
    @ConfigurationProperties("hotel.simulation.stream")
    record Settings(
            int perIp,
            int total,
            Duration poll,
            Duration heartbeat,
            Duration idle,
            Duration lifetime) {
        Settings {
            if (perIp < 1
                    || total < 1
                    || poll.toMillis() < 10
                    || heartbeat.compareTo(poll) < 0
                    || heartbeat.compareTo(Duration.ofSeconds(30)) > 0
                    || idle.compareTo(heartbeat) <= 0
                    || lifetime.compareTo(idle) < 0)
                throw new IllegalArgumentException("SSE 설정 범위를 확인하세요.");
        }
    }

    private final SandboxMapper boxes;
    private final OperationsMapper ops;
    private final Settings settings;
    private final SandboxPolicy policy;
    private final ExecutorService writers = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<SseEmitter, String> clients = new HashMap<>();

    SimulationStreams(
            SandboxMapper boxes, OperationsMapper ops, Settings settings, SandboxPolicy policy) {
        this.boxes = boxes;
        this.ops = ops;
        this.settings = settings;
        this.policy = policy;
    }

    @GetMapping(
            value = "/api/sandboxes/current/events/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(
            summary = "시계와 커밋된 업무 이벤트 구독",
            description =
                    "clock은 현재 상태, domain은 Trace JSON입니다. 기본 after=0부터 순서대로 전송합니다. 첫 접속에"
                            + " recent=true를 지정하면 최근 60건부터 시작합니다. 재접속 시 Last-Event-ID가 우선합니다.")
    @ApiResponse(
            responseCode = "200",
            description = "SSE clock, domain 및 하트비트 주석",
            content = @Content(mediaType = "text/event-stream", schema = @Schema(type = "string")))
    SseEmitter stream(
            Principal principal,
            HttpServletRequest request,
            HttpServletResponse response,
            @RequestHeader(value = "Last-Event-ID", required = false) String last,
            @RequestParam(defaultValue = "0") long after,
            @RequestParam(defaultValue = "false") boolean recent) {
        String s = principal.getName();
        String prefix = History.hash(s).substring(0, 16) + "-";
        long cursor =
                last == null && after == 0 && recent
                        ? Math.max(0, boxes.eventRevision(s) - 60)
                        : cursor(last, prefix, after);
        SseEmitter emitter = new SseEmitter(settings.lifetime().toMillis());
        String ip = request.getRemoteAddr();
        synchronized (clients) {
            if (clients.size() >= settings.total()
                    || Collections.frequency(clients.values(), ip) >= settings.perIp()) {
                throw new Problem(429, "STREAM_LIMIT");
            }
            clients.put(emitter, ip);
        }
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        emitter.onCompletion(() -> release(emitter));
        emitter.onError(e -> release(emitter));
        emitter.onTimeout(() -> release(emitter));
        try {
            writers.execute(() -> publish(emitter, s, prefix, cursor));
        } catch (RejectedExecutionException ex) {
            release(emitter);
            throw new Problem(429, "STREAM_LIMIT");
        }
        return emitter;
    }

    private long cursor(String last, String prefix, long after) {
        if (last != null) {
            require(
                    last.startsWith(prefix) && last.length() <= prefix.length() + 19,
                    "INVALID_CURSOR");
            try {
                after = Long.parseLong(last.substring(prefix.length()));
            } catch (NumberFormatException ex) {
                throw new Problem(400, "INVALID_CURSOR");
            }
        }
        require(after >= 0, "INVALID_CURSOR");
        return after;
    }

    private boolean connected(SseEmitter emitter) {
        synchronized (clients) {
            return clients.containsKey(emitter);
        }
    }

    private void release(SseEmitter emitter) {
        synchronized (clients) {
            clients.remove(emitter);
        }
    }

    // No transaction or database connection is held across a socket write.
    private void publish(SseEmitter out, String s, String prefix, long after) {
        long lastChange = System.nanoTime(), lastBeat = lastChange;
        Sandbox previous = null;
        try {
            out.send(SseEmitter.event().comment("connected").reconnectTime(2000));
            while (connected(out)) {
                Sandbox box = boxes.get(s);
                if (box == null) break;
                if (!box.equals(previous)) {
                    out.send(
                            SseEmitter.event()
                                    .name("clock")
                                    .data(
                                            Map.of(
                                                    "actorType",
                                                    Actor.SYSTEM,
                                                    "virtualNow",
                                                    box.virtualNow(),
                                                    "simState",
                                                    box.simState(),
                                                    "simSpeed",
                                                    box.simSpeed())));
                    previous = box;
                    lastChange = System.nanoTime();
                }
                for (Trace item : ops.events(s, after)) {
                    if (!connected(out)) return;
                    out.send(SseEmitter.event().id(prefix + item.seq()).name("domain").data(item));
                    after = item.seq();
                    lastChange = System.nanoTime();
                }
                long now = System.nanoTime();
                if (now - lastChange >= settings.idle().toNanos()) break;
                if (now - lastBeat >= settings.heartbeat().toNanos()) {
                    out.send(SseEmitter.event().comment("heartbeat"));
                    // A jump can hold the row. The next poll checks expiry/deletion via get().
                    boxes.keepAlive(s, policy.ttlSeconds());
                    lastBeat = now;
                }
                Thread.sleep(settings.poll());
            }
        } catch (IOException ex) {
            return; // The container dispatches an asynchronous socket error.
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ex) {
            if (connected(out))
                org.slf4j.LoggerFactory.getLogger(getClass())
                        .warn("SSE closed ({})", ex.getClass().getSimpleName());
        } finally {
            release(out);
        }
        out.complete();
    }

    @PreDestroy
    void close() {
        writers.shutdownNow();
    }
}
