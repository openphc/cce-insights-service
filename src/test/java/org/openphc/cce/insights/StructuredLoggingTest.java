package org.openphc.cce.insights;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The production JSON log line (logback-spring.xml, appender JSON, docker profile).
 * It must keep the fields that the Logstash encoder wrote before, with the same names.
 */
class StructuredLoggingTest {

    private final LoggerContext context = new LoggerContext();
    private final StructuredLogEncoder encoder = new StructuredLogEncoder();

    @BeforeEach
    void startEncoder() {
        // The same setting as application.yml: logging.structured.json.add.service
        MockEnvironment environment = new MockEnvironment()
                .withProperty("logging.structured.json.add.service", "cce-insights-service");
        context.putObject(Environment.class.getName(), environment);
        context.setMDCAdapter(new LogbackMDCAdapter());   // a new context has none; an event with no MDC needs it
        encoder.setContext(context);
        encoder.setFormat("logstash");
        encoder.setCharset(StandardCharsets.UTF_8);
        encoder.start();
    }

    @AfterEach
    void stopEncoder() {
        encoder.stop();
        context.stop();
    }

    @Test
    void writesTheLogstashFieldsTheMdcKeysAndTheServiceName() {
        LoggingEvent event = new LoggingEvent("test", context.getLogger("org.openphc.cce.insights.service.DashboardService"),
                Level.INFO, "dashboard loaded", null, null);
        event.setInstant(Instant.parse("2026-04-01T08:30:15.123Z"));
        event.setThreadName("http-nio-8084-exec-1");
        event.setMDCPropertyMap(Map.of(
                "requestId", "a1b2c3d4",
                "traceId", "4bf92f3577b34da6"));

        JsonNode json = encode(event);

        // For example 2026-04-01T14:00:15.123+05:30: local time with its offset, as before
        assertThat(OffsetDateTime.parse(json.path("@timestamp").asString()).toInstant())
                .isEqualTo(Instant.parse("2026-04-01T08:30:15.123Z"));
        assertThat(json.path("@version").asString()).isEqualTo("1");
        assertThat(json.path("message").asString()).isEqualTo("dashboard loaded");
        assertThat(json.path("logger_name").asString()).isEqualTo("org.openphc.cce.insights.service.DashboardService");
        assertThat(json.path("thread_name").asString()).isEqualTo("http-nio-8084-exec-1");
        assertThat(json.path("level").asString()).isEqualTo("INFO");
        assertThat(json.path("level_value").asInt()).isEqualTo(20000);
        assertThat(json.path("requestId").asString()).isEqualTo("a1b2c3d4");
        assertThat(json.path("traceId").asString()).isEqualTo("4bf92f3577b34da6");
        assertThat(json.path("service").asString()).isEqualTo("cce-insights-service");
    }

    @Test
    void writesTheStackTraceOfAnError() {
        LoggingEvent event = new LoggingEvent("test", context.getLogger("org.openphc.cce.insights.web.GlobalExceptionHandler"),
                Level.ERROR, "Unhandled exception", new IllegalStateException("clickhouse down"), null);

        JsonNode json = encode(event);

        assertThat(json.path("level").asString()).isEqualTo("ERROR");
        assertThat(json.path("stack_trace").asString())
                .startsWith("java.lang.IllegalStateException: clickhouse down");
    }

    private JsonNode encode(LoggingEvent event) {
        String line = new String(encoder.encode(event), StandardCharsets.UTF_8);
        assertThat(line).endsWith("\n");
        return JsonMapper.builder().build().readTree(line);
    }
}
