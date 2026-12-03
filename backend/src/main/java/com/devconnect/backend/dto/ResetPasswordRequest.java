package com.devconnect.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ResetPasswordRequest {
    @NotBlank(message = "Reset token is required.")
    @Size(max = 256, message = "Invalid reset token.")
    private String token;

    @NotBlank(message = "New password is required.")
    @Size(min = 6, max = 40, message = "Password must be between 6 and 40 characters.")
    private String newPassword;
}
