package com.wowcompanion.shared.application;

public class InvalidRequestException extends ApplicationException {
    public InvalidRequestException(String code, String message) {
        super(code, message);
    }
}
