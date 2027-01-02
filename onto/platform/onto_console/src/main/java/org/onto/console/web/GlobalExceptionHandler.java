package org.onto.console.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/** 全局异常 → 统一错误包（设计附录 B）。不暴露堆栈到响应体。 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException e) {
        if (e.error().httpStatus() >= 500) {
            log.error("request failed: code={}, message={}", e.error().code(), e.message(), e);
        } else {
            log.debug("request rejected: code={}, message={}", e.error().code(), e.message());
        }
        return ResponseEntity.status(e.error().httpStatus()).body(e.payload());
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class
    })
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception e) {
        ApiException mapped = new ApiException(ErrorCode.BAD_REQUEST, "请求格式非法");
        return ResponseEntity.status(400).body(mapped.payload());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException e) {
        ApiException mapped = new ApiException(ErrorCode.BAD_REQUEST, "不支持的请求方法");
        return ResponseEntity.status(400).body(mapped.payload());
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<Map<String, Object>> handleNotFound(Exception e) {
        ApiException mapped = new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "请求的资源不存在");
        return ResponseEntity.status(404).body(mapped.payload());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception e) {
        log.error("unexpected error", e);
        ApiException mapped = new ApiException(ErrorCode.INTERNAL, "服务内部错误");
        return ResponseEntity.status(500).body(mapped.payload());
    }
}
