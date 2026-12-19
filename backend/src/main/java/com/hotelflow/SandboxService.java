package com.hotelflow;

import static com.hotelflow.Hotel.*;
import static com.hotelflow.Problem.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;

@Service
class SandboxService {
    private final SecureRandom random = new SecureRandom();
    private final SandboxMapper boxes;
    private final SeedDataGenerator generator;
    private final SandboxPolicy policy;
    private final int workers;
    private final LocalDateTime initial;

    SandboxService(
            SandboxMapper boxes,
            SeedDataGenerator generator,
            SandboxPolicy policy,
            @Value("${hotel.housekeepers}") int workers,
            @Value("${hotel.initial-time}") String initial) {
        this.boxes = boxes;
        this.generator = generator;
        this.policy = policy;
        this.workers = workers;
        this.initial = LocalDateTime.parse(initial);
        if (workers < 1) throw new IllegalArgumentException("Staff count must be positive");
    }

    @Transactional
    public Session create(CreateSandbox input) {
        boxes.lockAdmissions();
        return initialize(input);
    }

    @Transactional
    public Session reset(String s) {
        boxes.lockAdmissions();
        if (boxes.removeCurrent(s) != 1) throw new Problem(401, "SANDBOX_INVALID_OR_EXPIRED");
        return initialize(new CreateSandbox(null, null));
    }

    @Transactional
    public Session restart(String s, boolean sameSeed) {
        boxes.lockAdmissions();
        Sandbox old = found(boxes.lock(s));
        if (boxes.removeCurrent(s) != 1) throw new Problem(401, "SANDBOX_INVALID_OR_EXPIRED");
        return initialize(new CreateSandbox(old.hotelName(), sameSeed ? old.seed() : null));
    }

    private void prune(int keep) {
        boxes.purgeExpired();
        if (boxes.count() > keep) boxes.trimTo(keep);
    }

    private Session initialize(CreateSandbox input) {
        String id = UUID.randomUUID().toString();
        String token =
                Base64.getUrlEncoder().withoutPadding().encodeToString(random.generateSeed(32));
        Sandbox box =
                new Sandbox(
                        id,
                        input.hotelName() == null ? "호텔 플로우 서울" : validated(input.hotelName()),
                        initial,
                        input.seed() == null ? random.nextLong() : input.seed(),
                        "RUNNING",
                        1);
        prune(policy.limitBeforeAdmission());
        boxes.create(box, History.hash(token), policy.ttlSeconds());
        boxes.rooms(id);
        boxes.staff(id, workers);
        generator.generate(box);
        boxes.anchor(id);
        return new Session(token, box);
    }

    String authenticate(String token) {
        String hash = History.hash(token);
        String refreshed = boxes.touch(hash, policy.ttlSeconds());
        return refreshed != null ? refreshed : boxes.activeSession(hash);
    }

    @Transactional
    public Sandbox rename(String s, Rename input) {
        found(boxes.lock(s));
        boxes.rename(s, validated(input.hotelName()));
        return boxes.get(s);
    }

    private String validated(String name) {
        require(
                name != null && !name.isBlank() && name.strip().length() <= 40,
                "INVALID_HOTEL_NAME");
        return name.strip();
    }

    @Scheduled(fixedDelayString = "${hotel.cleanup-ms}")
    @Transactional
    public void purge() {
        boxes.lockAdmissions();
        prune(policy.maxActive());
    }
}
