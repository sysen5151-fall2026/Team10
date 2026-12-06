package com.drivescope.controller;
import com.drivescope.service.InputValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.*;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    ResponseEntity<?> explicitStatus(org.springframework.web.server.ResponseStatusException error) {
        String message = Objects.requireNonNullElse(error.getReason(), "Request could not be completed");
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("timestamp", Instant.now(), "error", message));
    }
    @ExceptionHandler({org.springframework.dao.DataIntegrityViolationException.class,org.springframework.orm.ObjectOptimisticLockingFailureException.class}) @ResponseStatus(HttpStatus.CONFLICT)
    Map<String,Object> conflict(Exception e){return Map.of("error","Data was modified or duplicated. Refresh and try again.");}
    @ExceptionHandler(org.springframework.security.authentication.BadCredentialsException.class) @ResponseStatus(HttpStatus.UNAUTHORIZED)
    Map<String,Object> auth(Exception e){return Map.of("error","Invalid username or password");}
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String,Object> validation(Exception e){return Map.of("error","Complete all required valid fields");}
    @ExceptionHandler(InputValidationException.class) @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String,Object> invalidMedia(InputValidationException e) {
        return Map.of("timestamp", Instant.now(), "state", "REJECTED", "code", e.getCode(), "error", e.getMessage());
    }
    @ExceptionHandler(org.springframework.web.multipart.support.MissingServletRequestPartException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String,Object> missingUploadPart() {
        return invalidMedia(new InputValidationException("MISSING_MEDIA", "A media file is required"));
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class) @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    Map<String,Object> multipartTooLarge(MaxUploadSizeExceededException e) {
        return Map.of("timestamp", Instant.now(), "state", "REJECTED", "code", "SIZE_LIMIT",
                "error", "Multipart upload exceeds the configured limit");
    }
    @ExceptionHandler({IllegalArgumentException.class,NoSuchElementException.class}) @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String,Object> bad(Exception e){return Map.of("timestamp",Instant.now(),"error",e.getMessage()==null?"Invalid request":e.getMessage());}
    @ExceptionHandler(AccessDeniedException.class) @ResponseStatus(HttpStatus.FORBIDDEN)
    Map<String,Object> denied(Exception e){return Map.of("timestamp",Instant.now(),"error","No permission to access this resource");}
}
