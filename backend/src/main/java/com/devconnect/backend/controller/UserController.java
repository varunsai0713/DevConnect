package com.devconnect.backend.controller;

import com.devconnect.backend.dto.ChangePasswordRequest;
import com.devconnect.backend.dto.MessageResponse;
import com.devconnect.backend.dto.UserProfileRequest;
import com.devconnect.backend.dto.UserProfileResponse;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.UserRepository;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserController(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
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

    @PostMapping("/me/password")
    @Transactional
    public ResponseEntity<MessageResponse> createOrChangePassword(
            @AuthenticationPrincipal UserDetails principal,
            @Valid @RequestBody ChangePasswordRequest request) {
        User user = userRepository.findByUsername(principal.getUsername())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found."));

        boolean hasExistingPassword = user.getPassword() != null && !user.getPassword().isBlank();
        if (hasExistingPassword && passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "New password must be different from your current password.");
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        if (user.getGoogleSub() != null && !user.getGoogleSub().isBlank()) {
            user.setAuthProvider("LINKED");
        } else if (user.getAuthProvider() == null || user.getAuthProvider().isBlank()) {
            user.setAuthProvider("LOCAL");
        }
        userRepository.save(user);

        String message = hasExistingPassword
                ? "Password updated successfully."
                : "Password created successfully. You can now sign in with email and password as well.";
        return ResponseEntity.ok(new MessageResponse(message));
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
                user.getPortfolioUrl(),
                user.getPassword() != null && !user.getPassword().isBlank(),
                user.getAuthProvider() == null ? "LOCAL" : user.getAuthProvider());
    }
}
