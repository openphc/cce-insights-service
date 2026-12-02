package org.openphc.cce.insights.service;

/**
 * A record the request asks for does not exist (for example an unknown protocol definition).
 * The web layer answers it with HTTP 404 and the error code NOT_FOUND.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
