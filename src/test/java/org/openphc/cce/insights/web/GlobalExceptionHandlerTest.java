package org.openphc.cce.insights.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Errors the caller made keep their 4xx status; only the service's own faults are a 500. */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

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
    void anyOtherExceptionIsAnInternalError() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericError(new IllegalStateException("boom"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().getError().getCode()).isEqualTo("INTERNAL_ERROR");
    }
}
