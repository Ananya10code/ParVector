package com.yubi.parvector;

import com.yubi.parvector.benchmark.BenchmarkRunner;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.util.Arrays;

/**
 * ParVector dual-mode Spring Boot application:
 * - Default (`--batch`): runs deterministic valuation, invariant checks, and latency benchmark, then exits 0.
 * - Server (`--server`): starts embedded HTTP REST API on port 8080 for live interactive defense.
 */
@SpringBootApplication
public class ParVectorApplication {

    public static void main(String[] args) {
        boolean serverMode = Arrays.asList(args).contains("--server");
        SpringApplication app = new SpringApplication(ParVectorApplication.class);
        if (!serverMode) {
            app.setWebApplicationType(WebApplicationType.NONE);
        }
        app.run(args);
    }

    @Bean
    public CommandLineRunner cliRunner(BenchmarkRunner benchmarkRunner) {
        return args -> {
            boolean serverMode = Arrays.asList(args).contains("--server");
            if (!serverMode) {
                benchmarkRunner.runDefaultSuite();
            } else {
                System.out.println("ParVector Bond Pricing Engine REST API active on http://localhost:8080");
            }
        };
    }
}
