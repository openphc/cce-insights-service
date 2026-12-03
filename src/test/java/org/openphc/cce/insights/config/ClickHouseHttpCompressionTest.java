package org.openphc.cce.insights.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.clickhouse.jdbc.ClickHouseDriver;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * The ClickHouse driver, configured as application.yml configures the pool, must not offer ClickHouse an
 * HTTP content coding it cannot read.
 *
 * <p>ClickHouse 25.x+ compresses HTTP responses by default (enable_http_compression = 1) and picks the
 * coding by looking for "lz4", "zstd", "gzip", ... anywhere in Accept-Encoding. HttpClient 5.6 (managed by
 * Spring Boot 4) advertises lz4-framed, lz4-block, ... because commons-compress is on the classpath, so
 * ClickHouse answered "Content-Encoding: lz4", which HttpClient cannot decode: every query failed with
 * "Unsupported Content-Encoding: lz4" and the service never became ready.
 */
class ClickHouseHttpCompressionTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void driverDoesNotOfferLz4ContentCoding() throws Exception {
        List<String> acceptEncodings = new CopyOnWriteArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            List<String> values = exchange.getRequestHeaders().get("Accept-Encoding");
            acceptEncodings.add(values == null ? "" : String.join(",", values));
            byte[] body = "Code: 0. DB::Exception: fake server. (TEST)".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        Properties properties = new Properties();
        properties.putAll(dataSourcePropertiesFromApplicationYml());
        properties.setProperty("user", "default");
        properties.setProperty("password", "");

        String url = "jdbc:clickhouse://127.0.0.1:" + server.getAddress().getPort() + "/default";
        try (Connection ignored = new ClickHouseDriver().connect(url, properties)) {
            // the fake server answers every query with an error, so a connection is not expected
        } catch (Exception expected) {
            // connecting asks the server for its version; that request is the one inspected
        }

        assertThat(acceptEncodings).as("requests the driver sent").isNotEmpty();
        assertThat(acceptEncodings).as("Accept-Encoding of each request")
                .allSatisfy(value -> assertThat(value.toLowerCase()).doesNotContain("lz4"));
    }

    /** spring.datasource.hikari.data-source-properties, bound the way Spring Boot binds it. */
    private static Map<String, String> dataSourcePropertiesFromApplicationYml() throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        Map<String, String> properties = new Binder(ConfigurationPropertySources.get(environment))
                .bind("spring.datasource.hikari.data-source-properties", Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
        assertThat(properties).as("data-source-properties in application.yml")
                .containsEntry("http_header_Accept-Encoding", "identity");
        return properties;
    }
}
