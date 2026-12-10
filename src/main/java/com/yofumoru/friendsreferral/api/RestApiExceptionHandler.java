package com.yofumoru.friendsreferral.api;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class RestApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(Exception.class)
    public @Nullable ResponseEntity<Object> handleUnexpectedException(Exception exception, WebRequest request) {
        if (exception instanceof ErrorResponse error) {
            return handleExceptionInternal(exception, null, error.getHeaders(), error.getStatusCode(), request);
        }
        return handleExceptionInternal(exception, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(
            Exception exception, @Nullable Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {

        if (status.is5xxServerError()) {
            logger.error("REST request failed with HTTP " + status.value(), exception);
        }

        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        return super.handleExceptionInternal(exception, toProblem(exception, status), responseHeaders, status, request);
    }

    private static ProblemDetail toProblem(Exception exception, HttpStatusCode status) {
        if (status.is5xxServerError()) {
            return problem(status, statusCode(status), "The server could not complete the request.");
        }

        return switch (exception) {
            case MethodArgumentNotValidException invalid -> validationProblem(status, invalid.getAllErrors().stream()
                    .map(error -> violation(null, error))
                    .toList());
            case HandlerMethodValidationException invalid -> validationProblem(status, methodViolations(invalid));
            case HttpMessageNotReadableException ignored -> problem(status, "INVALID_REQUEST_BODY",
                    "The request body is missing or is not valid for this endpoint.");
            case MissingServletRequestParameterException ignored -> problem(status, "MISSING_PARAMETER",
                    "A required request parameter is missing.");
            case TypeMismatchException ignored -> problem(status, "INVALID_PARAMETER",
                    "A request parameter has an invalid value.");
            default -> problem(status, statusCode(status), switch (status.value()) {
                case 400 -> "The request is invalid.";
                case 401 -> "Authentication is required for this request.";
                case 403 -> "Access to this resource is forbidden.";
                case 404 -> "The requested resource was not found.";
                case 405 -> "This HTTP method is not allowed for the resource.";
                case 406 -> "The requested response format is not supported.";
                case 409 -> "The request conflicts with the current state of the resource.";
                case 415 -> "The request content type is not supported.";
                default -> "The request could not be completed.";
            });
        };
    }

    private static List<Violation> methodViolations(HandlerMethodValidationException exception) {
        List<Violation> violations = new ArrayList<>();
        for (var result : exception.getParameterValidationResults()) {
            String parameter = result.getMethodParameter().getParameterName();
            for (var error : result.getResolvableErrors()) {
                violations.add(violation(parameter, error));
            }
        }
        for (var error : exception.getCrossParameterValidationResults()) {
            violations.add(violation(null, error));
        }
        return violations;
    }

    private static Violation violation(@Nullable String parameter, MessageSourceResolvable error) {
        String field = error instanceof FieldError fieldError ? fieldError.getField() : parameter;
        String message = error.getDefaultMessage();
        return new Violation(field, message != null ? message : "Invalid value.");
    }

    private static ProblemDetail validationProblem(HttpStatusCode status, List<Violation> violations) {
        ProblemDetail problem = problem(status, "VALIDATION_FAILED", "Request validation failed.");
        problem.setProperty("fieldErrors", violations);
        return problem;
    }

    private static ProblemDetail problem(HttpStatusCode status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setProperty("code", code);
        return problem;
    }

    private static String statusCode(HttpStatusCode status) {
        HttpStatus knownStatus = HttpStatus.resolve(status.value());
        return knownStatus != null ? knownStatus.name() : "HTTP_" + status.value();
    }

    private record Violation(@Nullable String field, String message) {
    }
}
