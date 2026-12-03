package org.openphc.cce.insights.web;

import lombok.extern.slf4j.Slf4j;
import org.openphc.cce.insights.service.NotFoundException;
import org.openphc.cce.insights.web.dto.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Slf4j
@ControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class,
                        MissingServletRequestParameterException.class})
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error("VALIDATION_ERROR", ex.getMessage()));
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleDatabaseError(org.springframework.dao.DataAccessException ex) {
        log.error("Database error", ex);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("SERVICE_UNAVAILABLE", "Database unavailable"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericError(Exception ex) {
        // Spring MVC's own exceptions carry the status they stand for: a path with no endpoint
        // (NoResourceFoundException) is a 404, a wrong method a 405, and so on. Answering them
        // with a 500 would report the caller's mistake as a fault of the service.
        if (ex instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
            return clientError(errorResponse, ex);
        }
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("INTERNAL_ERROR", "An unexpected error occurred"));
    }

    /**
     * The caller's mistake, with the status and headers Spring MVC chose for it. The headers matter:
     * a 405 must list the allowed methods in Allow (RFC 9110, section 15.5.6), and a 415 names the
     * accepted media types in Accept or Accept-Patch, as a 406 does in Accept.
     */
    private ResponseEntity<ApiResponse<Void>> clientError(ErrorResponse errorResponse, Exception ex) {
        HttpStatusCode status = errorResponse.getStatusCode();
        HttpStatus known = HttpStatus.resolve(status.value());
        String detail = errorResponse.getBody().getDetail();
        log.debug("Request rejected with {}: {}", status, detail);
        return ResponseEntity.status(status)
                .headers(errorResponse.getHeaders())
                .body(ApiResponse.error(known != null ? known.name() : String.valueOf(status.value()),
                        detail != null ? detail : ex.getMessage()));
    }
}
