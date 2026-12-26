package com.stressguard.shared.error;

import com.stressguard.shared.web.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * One error format for the whole API (RFC 9457 "problem details") with a stable machine-readable "code" and
 * the request id. Unexpected errors return a generic message; the detail goes only to the log.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ApplicationEventPublisher events;

    public GlobalExceptionHandler(ApplicationEventPublisher events) {
        this.events = events;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> handleApi(ApiException ex) {
        return problem(ex.status(), ex.code(), ex.getMessage(), ex instanceof InvalidRequestException invalid ? invalid.errors() : null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleDenied(AccessDeniedException ex, HttpServletRequest request) {
        events.publishEvent(new AccessDeniedEvent(request.getMethod(), request.getRequestURI()));
        return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "You are not allowed to do this", null);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<Object> handleConstraint(ConstraintViolationException ex) {
        List<Map<String, String>> errors = ex.getConstraintViolations().stream()
                .map(v -> Map.of("field", v.getPropertyPath().toString(), "message", v.getMessage())).toList();
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is not valid", errors);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<Object> handleLock(OptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "CONCURRENT_UPDATE", "Someone changed this at the same time. Reload and retry.", null);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Object> handleIntegrity(DataIntegrityViolationException ex) {
        String detail = String.valueOf(ex.getMostSpecificCause().getMessage());
        if (detail.contains("users_email_key")) {
            return problem(HttpStatus.CONFLICT, "EMAIL_TAKEN", "This e-mail address is already registered", null);
        }
        if (detail.contains("branches_org_name_key") || detail.contains("departments_org_name_key")
                || detail.contains("devices_user_name_key")) {
            return problem(HttpStatus.CONFLICT, "NAME_TAKEN", "This name is already used", null);
        }
        if (detail.contains("violates foreign key constraint") && detail.contains("is still referenced")) {
            return problem(HttpStatus.CONFLICT, "IN_USE", "This item is still in use and cannot be deleted", null);
        }
        log.warn("Data integrity violation: {}", detail);
        return problem(HttpStatus.CONFLICT, "CONFLICT", "The change conflicts with existing data", null);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex) {
        log.error("Unexpected error (request {})", RequestIdFilter.current(), ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Something went wrong on our side", null);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex, HttpHeaders headers,
                                                                  HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = new ArrayList<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.add(Map.of("field", fe.getField(), "message", String.valueOf(fe.getDefaultMessage())));
        }
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is not valid", errors);
    }

    /** Standard Spring MVC errors (bad JSON, wrong method, ...) get the same decoration. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
                                                             HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail detail) {
            decorate(detail, "HTTP_" + statusCode.value());
        }
        return response;
    }

    private static ResponseEntity<Object> problem(HttpStatus status, String code, String message, Object errors) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(status.getReasonPhrase());
        if (errors != null) {
            detail.setProperty("errors", errors);
        }
        decorate(detail, code);
        return ResponseEntity.status(status).body(detail);
    }

    private static void decorate(ProblemDetail detail, String code) {
        if (detail.getProperties() == null || !detail.getProperties().containsKey("code")) {
            detail.setProperty("code", code);
        }
        detail.setProperty("requestId", RequestIdFilter.current());
        detail.setProperty("timestamp", Instant.now().toString());
    }
}
