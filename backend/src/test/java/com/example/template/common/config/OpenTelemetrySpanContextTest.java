package com.example.template.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.junit.jupiter.api.Test;

class OpenTelemetrySpanContextTest {

    private final OpenTelemetrySpanContext spanContext = new OpenTelemetrySpanContext();

    @Test
    void noExemplarWithoutCurrentSpan() {
        assertThat(spanContext.getCurrentTraceId()).isNull();
        assertThat(spanContext.getCurrentSpanId()).isNull();
        assertThat(spanContext.isCurrentSpanSampled()).isFalse();
    }

    @Test
    void usesCurrentSpan() {
        try (SdkTracerProvider provider = tracerProvider(Sampler.alwaysOn())) {
            Span span = provider.get("test").spanBuilder("request").startSpan();
            try (Scope ignored = span.makeCurrent()) {
                assertThat(spanContext.getCurrentTraceId())
                        .isEqualTo(span.getSpanContext().getTraceId());
                assertThat(spanContext.getCurrentSpanId())
                        .isEqualTo(span.getSpanContext().getSpanId());
                assertThat(spanContext.isCurrentSpanSampled()).isTrue();
            } finally {
                span.end();
            }
        }
    }

    @Test
    void notSampledSpanIsNotExemplar() {
        try (SdkTracerProvider provider = tracerProvider(Sampler.alwaysOff())) {
            Span span = provider.get("test").spanBuilder("request").startSpan();
            try (Scope ignored = span.makeCurrent()) {
                assertThat(spanContext.isCurrentSpanSampled()).isFalse();
            } finally {
                span.end();
            }
        }
    }

    // span processor 가 없으면 SDK가 기록하지 않는 빈 span 을 돌려주므로 하나 붙인다
    private static SdkTracerProvider tracerProvider(Sampler sampler) {
        return SdkTracerProvider.builder()
                .setSampler(sampler)
                .addSpanProcessor(SimpleSpanProcessor.create(InMemorySpanExporter.create()))
                .build();
    }
}
