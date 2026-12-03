package com.example.template;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.prometheus.metrics.tracer.common.SpanContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class ObservabilityTests {

    @LocalServerPort
    private int port;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private ApplicationContext context;

    @Test
    void exposesPrometheusMetricsOnManagementPort() {
        RestClient.create("http://localhost:" + port)
                .get()
                .uri("/api/items")
                .retrieve()
                .toBodilessEntity();

        String metrics = RestClient.create("http://localhost:" + managementPort)
                .get()
                .uri("/actuator/prometheus")
                .retrieve()
                .body(String.class);

        assertThat(metrics)
                .contains("http_server_requests_seconds_bucket")
                .contains("uri=\"/api/items\"")
                .contains("application=\"backend\"")
                .contains("hikaricp_connections_active");
    }

    // 메트릭은 Micrometer 하나로 /actuator/prometheus 에서만 나간다 (Alloy가 가져감).
    // 트레이스는 에이전트가 만들고, exemplar 는 OpenTelemetrySpanContext 로 에이전트의 트레이스 id 를 넣는다
    @Test
    void exportsMetricsOnlyThroughPrometheusWithExemplars() {
        assertThat(context.getBeansOfType(MeterRegistry.class).values())
                .extracting(registry -> registry.getClass().getSimpleName())
                .containsOnly("PrometheusMeterRegistry");
        assertThat(context.getBean(SpanContext.class).getClass().getSimpleName())
                .isEqualTo("OpenTelemetrySpanContext");
    }
}
