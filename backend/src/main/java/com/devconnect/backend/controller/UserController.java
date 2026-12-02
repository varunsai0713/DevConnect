package com.devconnect.backend.controller;

import com.devconnect.backend.dto.UserProfileRequest;
import com.devconnect.backend.dto.UserProfileResponse;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserRepository userRepository;

    public UserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<UserProfileResponse> getAllUsers() {
        return userRepository.findAll().stream().map(this::toResponse).toList();
    }

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public ResponseEntity<UserProfileResponse> getCurrentUser(@AuthenticationPrincipal UserDetails principal) {
        return userRepository.findByUsername(principal.getUsername())
                .map(user -> ResponseEntity.ok(toResponse(user)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/me")
    @Transactional
    public ResponseEntity<UserProfileResponse> updateCurrentUser(
            @AuthenticationPrincipal UserDetails principal,
            @RequestBody UserProfileRequest profile) {
        return userRepository.findByUsername(principal.getUsername())
                .map(user -> {
                    applyProfileUpdates(user, profile);
                    return ResponseEntity.ok(toResponse(userRepository.save(user)));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<UserProfileResponse> getUserById(@PathVariable Long id) {
        return userRepository.findById(id)
                .map(user -> ResponseEntity.ok(toResponse(user)))
                .orElseGet(() -> ResponseEntity.<UserProfileResponse>notFound().build());
    }

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<UserProfileResponse> updateUser(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails principal,
            @RequestBody UserProfileRequest profile) {
        return userRepository.findById(id)
                .map(user -> {
                    if (!user.getUsername().equals(principal.getUsername())) {
                        return ResponseEntity.status(403).<UserProfileResponse>build();
                    }
                    applyProfileUpdates(user, profile);
                    return ResponseEntity.ok(toResponse(userRepository.save(user)));
                })
                .orElseGet(() -> ResponseEntity.<UserProfileResponse>notFound().build());
    }

    private void applyProfileUpdates(User user, UserProfileRequest profile) {
        if (profile.getFullName() != null) user.setFullName(profile.getFullName());
        if (profile.getEmail() != null) user.setEmail(profile.getEmail());
        if (profile.getRole() != null) user.setRole(profile.getRole());
        if (profile.getExperience() != null) user.setExperience(profile.getExperience());
        if (profile.getLocation() != null) user.setLocation(profile.getLocation());
        if (profile.getAvatar() != null && !profile.getAvatar().isBlank()) {
            user.setAvatar(profile.getAvatar());
        }
        if (profile.getBio() != null) user.setBio(profile.getBio());
        if (profile.getSkills() != null) user.setSkills(profile.getSkills());
        if (profile.getGithubUrl() != null) user.setGithubUrl(profile.getGithubUrl());
        if (profile.getLinkedinUrl() != null) user.setLinkedinUrl(profile.getLinkedinUrl());
        if (profile.getPortfolioUrl() != null) user.setPortfolioUrl(profile.getPortfolioUrl());
    }

    private UserProfileResponse toResponse(User user) {
        return new UserProfileResponse(
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getEmail(),
                user.getRole(),
                user.getExperience(),
                user.getLocation(),
                user.getAvatar(),
                user.getBio(),
                user.getSkills() == null ? List.of() : user.getSkills(),
                user.getGithubUrl(),
                user.getLinkedinUrl(),
                user.getPortfolioUrl());
    }
}
