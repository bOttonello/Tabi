package com.tabi.auth;

public enum UserRole {
    MANAGER("Gerente"),
    WAITER("Mesero"),
    COOK("Cocinero");

    private final String displayName;

    UserRole(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }
}
