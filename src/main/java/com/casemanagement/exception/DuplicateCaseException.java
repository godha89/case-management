package com.casemanagement.exception;

public class DuplicateCaseException extends RuntimeException {
    public DuplicateCaseException(String message) {
        super(message);
    }
}
