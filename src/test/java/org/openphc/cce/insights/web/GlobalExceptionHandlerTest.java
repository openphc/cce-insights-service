package org.openphc.cce.insights.web;

import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.service.NotFoundException;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link GlobalExceptionHandler} — maps exception types to the standard
 * {@link ApiResponse} error envelope and HTTP status, without leaking internal detail on 5xx.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void handleNotFound_returns404WithMessage() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleNotFound(new NotFoundException("protocol 7 not found"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().getError().getCode()).isEqualTo("NOT_FOUND");
        assertThat(response.getBody().getError().getMessage()).isEqualTo("protocol 7 not found");
    }

    @Test
    void handleBadRequest_returns400ValidationError() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleBadRequest(new IllegalArgumentException("bad interval"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getError().getCode()).isEqualTo("VALIDATION_ERROR");
        assertThat(response.getBody().getError().getMessage()).isEqualTo("bad interval");
    }

    @Test
    void handleDatabaseError_returns503WithGenericMessage() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleDatabaseError(new DataAccessException("clickhouse boom") {});

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().getError().getCode()).isEqualTo("SERVICE_UNAVAILABLE");
        // Internal detail must not leak.
        assertThat(response.getBody().getError().getMessage()).isEqualTo("Database unavailable");
    }

    @Test
    void handleGenericError_returns500WithMaskedMessage() {
        ResponseEntity<ApiResponse<Void>> response =
                handler.handleGenericError(new RuntimeException("stack trace with secrets"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getError().getCode()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().getError().getMessage()).isEqualTo("An unexpected error occurred");
    }

    @Test
    void aPathWithNoEndpointIsNotFound() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericError(
                new NoResourceFoundException(HttpMethod.GET, "/v1/insights/no-such-endpoint", "v1/insights/no-such-endpoint"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().getError().getCode()).isEqualTo("NOT_FOUND");
    }

    @Test
    void aMethodTheEndpointDoesNotHaveIsMethodNotAllowed() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericError(
                new HttpRequestMethodNotSupportedException("DELETE", Set.of("GET")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody().getError().getCode()).isEqualTo("METHOD_NOT_ALLOWED");
    }

    @Test
    void aMethodNotAllowedListsTheAllowedMethods() {
        // RFC 9110, section 15.5.6: a 405 must carry an Allow header.
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericError(
                new HttpRequestMethodNotSupportedException("DELETE", Set.of("GET", "HEAD")));

        assertThat(response.getHeaders().getAllow()).containsExactlyInAnyOrder(HttpMethod.GET, HttpMethod.HEAD);
    }

    @Test
    void anUnsupportedMediaTypeNamesTheAcceptedTypes() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericError(
                new HttpMediaTypeNotSupportedException(MediaType.TEXT_PLAIN, List.of(MediaType.APPLICATION_JSON)));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(response.getHeaders().getAccept()).containsExactly(MediaType.APPLICATION_JSON);
    }
}
