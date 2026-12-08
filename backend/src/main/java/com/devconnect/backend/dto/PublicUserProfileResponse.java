package com.devconnect.backend.dto;

import java.util.List;

/**
 * Public-safe user profile representation. Excludes email, password hash,
 * Google subject identifiers, and authentication tokens.
 */
public record PublicUserProfileResponse(
        Long id,
        String username,
        String fullName,
        String role,
        String experience,
        String location,
        String avatar,
        String bio,
        List<String> skills,
        String githubUrl,
        String linkedinUrl,
        String portfolioUrl,
        String connectionStatus,
        Long connectionRequestId,
        Long conversationId) {
}
