package com.example.template.common.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

@Configuration(proxyBeanMethods = false)
public class ObservationConfig {

    // 메트릭 수집(/actuator/prometheus) 요청은 15초마다 오므로 http.server.requests 메트릭에서 뺀다.
    // 트레이스는 에이전트가 만들므로 여기서 걸러지지 않는다. Alloy(infra/observability)의 tail_sampling 이 통째로 버린다
    @Bean
    ObservationPredicate skipActuatorObservations() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext request
                && request.getCarrier().getRequestURI().startsWith("/actuator"));
    }

    // Prometheus 메트릭 exemplar 에 에이전트가 만든 트레이스 id 를 넣는다
    @Bean
    io.prometheus.metrics.tracer.common.SpanContext openTelemetrySpanContext() {
        return new OpenTelemetrySpanContext();
    }
}
