package com.graphanalytics.controller;

import com.graphanalytics.algorithm.AlgorithmTimeoutException;
import com.graphanalytics.service.ServerBusyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

@ControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(e.getMessage());
    }

    /**
     * 422: the request is valid but too big to finish within app.algorithms.time-limit,
     * so sending it again unchanged won't help.
     */
    @ExceptionHandler(AlgorithmTimeoutException.class)
    public ResponseEntity<String> handleTimeout(AlgorithmTimeoutException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(e.getMessage());
    }

    /** 503 with Retry-After: every slot for expensive algorithms is taken; retrying later can work. */
    @ExceptionHandler(ServerBusyException.class)
    public ResponseEntity<String> handleBusy(ServerBusyException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfter().toSeconds()))
                .body(e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<String> handleIllegalState(IllegalStateException e) {
        return ResponseEntity.internalServerError().body(e.getMessage());
    }
}
