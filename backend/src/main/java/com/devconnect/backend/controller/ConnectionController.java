package com.devconnect.backend.controller;

import com.devconnect.backend.dto.ConnectionRequestResponse;
import com.devconnect.backend.dto.PublicUserProfileResponse;
import com.devconnect.backend.service.ConnectionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/connections")
public class ConnectionController {

    private final ConnectionService connectionService;

    public ConnectionController(ConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    @GetMapping
    public ResponseEntity<List<PublicUserProfileResponse>> listConnections(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.getConnections(principal.getUsername()));
    }

    @PostMapping("/requests/{targetUserId}")
    public ResponseEntity<ConnectionRequestResponse> sendRequest(
            @PathVariable Long targetUserId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.sendRequest(targetUserId, principal.getUsername()));
    }

    @GetMapping("/requests/incoming")
    public ResponseEntity<List<ConnectionRequestResponse>> listIncomingRequests(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.getIncomingRequests(principal.getUsername()));
    }

    @GetMapping("/requests/outgoing")
    public ResponseEntity<List<ConnectionRequestResponse>> listOutgoingRequests(
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.getOutgoingRequests(principal.getUsername()));
    }

    @PostMapping("/requests/{requestId}/accept")
    public ResponseEntity<ConnectionRequestResponse> acceptRequest(
            @PathVariable Long requestId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.acceptRequest(requestId, principal.getUsername()));
    }

    @PostMapping("/requests/{requestId}/reject")
    public ResponseEntity<ConnectionRequestResponse> rejectRequest(
            @PathVariable Long requestId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.rejectRequest(requestId, principal.getUsername()));
    }

    @PostMapping("/requests/{requestId}/cancel")
    public ResponseEntity<ConnectionRequestResponse> cancelRequest(
            @PathVariable Long requestId,
            @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(connectionService.cancelRequest(requestId, principal.getUsername()));
    }
}
