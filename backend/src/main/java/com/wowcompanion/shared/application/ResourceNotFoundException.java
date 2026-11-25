package com.wowcompanion.shared.application;

public class ResourceNotFoundException extends ApplicationException {
    public ResourceNotFoundException(String code, String message) {
        super(code, message);
    }
}
