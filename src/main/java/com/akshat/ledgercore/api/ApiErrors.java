package com.akshat.ledgercore.api;

import com.akshat.ledgercore.account.AccountNotFoundException;
import com.akshat.ledgercore.ledger.IdempotencyConflictException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class ApiErrors {
    static final class NotFound extends RuntimeException {}

    @ExceptionHandler({NotFound.class, AccountNotFoundException.class})
    ResponseEntity<ApiModels.Error> missing() { return error(404, "NOT_FOUND"); }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiModels.Error> invalid() { return error(400, "INVALID_REQUEST"); }

    @ExceptionHandler(IdempotencyConflictException.class)
    ResponseEntity<ApiModels.Error> conflict() { return error(409, "IDEMPOTENCY_CONFLICT"); }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ApiModels.Error> database() { return error(503, "DATABASE_UNAVAILABLE"); }

    static ResponseEntity<ApiModels.Error> error(int status, String code) {
        return ResponseEntity.status(status).body(new ApiModels.Error(code));
    }
}
