package com.devconnect.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class GoogleLinkRequest {
    @NotBlank(message = "Google account linking token is required.")
    @Size(max = 256, message = "Invalid linking token.")
    private String linkingToken;

    @NotBlank(message = "Your existing DevConnect password is required to link Google.")
    @Size(min = 1, max = 100, message = "Invalid password.")
    private String password;
}
