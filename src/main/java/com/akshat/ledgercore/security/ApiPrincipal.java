package com.akshat.ledgercore.security;

import java.util.UUID;

public record ApiPrincipal(UUID id, Role role) {
    public enum Role { USER, ADMIN }
}
