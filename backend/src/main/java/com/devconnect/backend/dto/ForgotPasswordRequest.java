package com.devconnect.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ForgotPasswordRequest {
    @NotBlank(message = "Email address is required.")
    @Email(message = "Please provide a valid email address.")
    @Size(max = 100, message = "Email address is too long.")
    private String email;

    public void setEmail(String email) {
        this.email = email != null ? email.trim() : null;
    }
}
