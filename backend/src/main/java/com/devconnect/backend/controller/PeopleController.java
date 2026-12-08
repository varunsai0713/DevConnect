package com.devconnect.backend.controller;

import com.devconnect.backend.dto.PagedPeopleResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.service.PeopleService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/people")
public class PeopleController {

    private final PeopleService peopleService;

    public PeopleController(PeopleService peopleService) {
        this.peopleService = peopleService;
    }

    @GetMapping("/search")
    public ResponseEntity<PagedPeopleResponse> searchUsers(
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(peopleService.searchUsers(query, page, size, principal.getUsername()));
    }

    @GetMapping("/{userId}")
    public ResponseEntity<PublicUserProfileResponse> getPublicProfile(
            @PathVariable Long userId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(peopleService.getPublicProfile(userId, principal.getUsername()));
    }
}
