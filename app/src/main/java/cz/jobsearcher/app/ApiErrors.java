package cz.jobsearcher.app;

import cz.jobsearcher.store.BundleException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrors {
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

  @ExceptionHandler(BundleException.class)
  ResponseEntity<Map<String, Object>> bundle(BundleException e) {
    var status =
        e.reason() == BundleException.Reason.TOO_LARGE
            ? HttpStatus.CONTENT_TOO_LARGE
            : HttpStatus.BAD_REQUEST;
    return ResponseEntity.status(status)
        .body(Map.of("status", status.value(), "error", e.getMessage()));
  }

  @ExceptionHandler(DataService.BusyException.class)
  ResponseEntity<Map<String, Object>> busy(DataService.BusyException e) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(Map.of("status", 409, "error", e.getMessage()));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Map<String, Object>> other(Exception e) throws Exception {
    if (e instanceof org.springframework.web.ErrorResponse
        || e instanceof jakarta.servlet.ServletException) {
      throw e; // framework errors keep their own status (404, 405, 415, ...)
    }
    LOG.error("request failed", e);
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(Map.of("status", 500, "error", "internal error"));
  }
}
