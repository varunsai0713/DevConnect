package com.devconnect.backend.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class JwtResponse {
    private String token;
    private Long id;
    private String username;
    private String email;
    private String fullName;
    private String role;
    private String avatar;
    private boolean hasPassword = true;
    private String authProvider = "LOCAL";

    public JwtResponse(String token, Long id, String username, String email, String fullName, String role) {
        this.token = token;
        this.id = id;
        this.username = username;
        this.email = email;
        this.fullName = fullName;
        this.role = role;
    }

    public JwtResponse(String token, Long id, String username, String email, String fullName, String role, String avatar) {
        this(token, id, username, email, fullName, role);
        this.avatar = avatar;
    }
}
