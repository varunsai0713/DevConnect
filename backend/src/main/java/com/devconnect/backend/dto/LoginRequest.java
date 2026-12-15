package com.devconnect.backend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank
    private String username;

    @NotBlank
    private String password;

    public void setUsername(String username) {
        this.username = username != null ? username.trim() : null;
    }
}
