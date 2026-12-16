package com.hotelflow;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.annotation.*;
import org.apache.ibatis.annotations.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface SandboxStart {}

@Mapper
interface StartCounter {
    @Insert("""
        INSERT INTO hotel.sandbox_start_limit AS counter VALUES(#{ip},statement_timestamp(),1)
        ON CONFLICT(ip_hash) DO UPDATE SET
          attempts=CASE WHEN counter.started_at <= statement_timestamp()-interval '1 minute'
                        THEN 1 ELSE counter.attempts+1 END,
          started_at=CASE WHEN counter.started_at <= statement_timestamp()-interval '1 minute'
                          THEN statement_timestamp() ELSE counter.started_at END
        WHERE counter.attempts < #{limit} OR counter.started_at <= statement_timestamp()-interval '1 minute'
        """)
    int take(String ip, int limit);

    @Delete("DELETE FROM hotel.sandbox_start_limit WHERE started_at < now()-interval '1 minute'")
    void prune();
}

@Component
class SandboxStartLimit implements HandlerInterceptor, WebMvcConfigurer {
    private final StartCounter counter;
    private final int limit;

    SandboxStartLimit(StartCounter counter, @Value("${hotel.sandbox.starts-per-minute:60}") int limit) {
        this.counter = counter;
        this.limit = limit;
        if (limit < 1) throw new IllegalArgumentException("starts-per-minute");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod method && method.hasMethodAnnotation(SandboxStart.class)
                && counter.take(History.hash(request.getRemoteAddr()), limit) == 0) {
            response.setHeader("Retry-After", "60");
            throw new Problem(429, "SANDBOX_RATE_LIMIT");
        }
        return true;
    }

    @Scheduled(fixedDelay = 600000)
    void prune() {
        counter.prune();
    }
}
