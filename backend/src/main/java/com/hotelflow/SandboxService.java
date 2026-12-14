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
    private final long ttl;
    private final int workers;
    private final LocalDateTime initial;

    SandboxService(
            SandboxMapper boxes,
            SeedDataGenerator generator,
            @Value("${hotel.ttl-minutes}") long ttl,
            @Value("${hotel.housekeepers}") int workers,
            @Value("${hotel.initial-time}") String initial) {
        this.boxes = boxes;
        this.generator = generator;
        this.ttl = ttl;
        this.workers = workers;
        this.initial = LocalDateTime.parse(initial);
        if (workers < 1 || ttl < 1)
            throw new IllegalArgumentException("Staff count and TTL must be positive");
    }

    @Transactional
    public Session create(CreateSandbox input) {
        String id = UUID.randomUUID().toString();
        String token =
                Base64.getUrlEncoder().withoutPadding().encodeToString(random.generateSeed(32));
        Sandbox box =
                new Sandbox(
                        id,
                        input.hotelName() == null ? "호텔 플로우 서울" : validated(input.hotelName()),
                        initial,
                        input.seed() == null ? random.nextLong() : input.seed());
        boxes.create(box, History.hash(token), ttl);
        boxes.rooms(id);
        boxes.staff(id, workers);
        generator.generate(box);
        return new Session(token, box);
    }

    String authenticate(String token) {
        return boxes.touch(History.hash(token), ttl);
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
    public void purge() {
        boxes.purge();
    }
}
