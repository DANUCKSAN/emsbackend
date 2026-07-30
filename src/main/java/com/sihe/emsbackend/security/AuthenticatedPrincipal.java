package com.sihe.emsbackend.security;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.security.Principal;
import java.util.Objects;

/**
 * The authenticated EventHub account attached to Spring Security's Authentication.
 */
public final class AuthenticatedPrincipal implements Principal {

    private final Long id;
    private final String type;
    private final String email;

    public AuthenticatedPrincipal(Long id, String type, String email) {
        this.id = Objects.requireNonNull(id, "id");
        this.type = Objects.requireNonNull(type, "type");
        this.email = Objects.requireNonNull(email, "email");
    }

    public Long getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getEmail() {
        return email;
    }

    @Override
    @JsonIgnore
    public String getName() {
        return email;
    }
}
