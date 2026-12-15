package com.hotelflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@EnableConfigurationProperties({
    SandboxPolicy.class,
    SimulationStreams.Settings.class,
    AiSettings.class
})
public class HotelFlowApplication {
    public static void main(String[] args) {
        SpringApplication.run(HotelFlowApplication.class, args);
    }
}
