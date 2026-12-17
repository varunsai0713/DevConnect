
package com.devconnect.backend.controller;

import com.devconnect.backend.service.PushSubscriptionService;
import com.devconnect.backend.service.WebPushDeliveryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/push")
public class PushSubscriptionController {

    private final PushSubscriptionService subscriptionService;
    private final WebPushDeliveryService webPushDeliveryService;

    public PushSubscriptionController(
            PushSubscriptionService subscriptionService,
            WebPushDeliveryService webPushDeliveryService) {
        this.subscriptionService = subscriptionService;
        this.webPushDeliveryService = webPushDeliveryService;
    }

    @GetMapping("/public-key")
    public ResponseEntity<Map<String, Object>> getPublicKey() {
        return ResponseEntity.ok(Map.of(
                "enabled", webPushDeliveryService.isConfigured(),
                "publicKey", webPushDeliveryService.getPublicKey()));
    }

    @PostMapping("/subscribe")
    public ResponseEntity<Map<String, String>> subscribe(
            @RequestBody SubscriptionRequest request,
            @AuthenticationPrincipal UserDetails principal) {

        if (request == null || request.keys() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid push subscription");
        }

        subscriptionService.saveSubscription(
                principal.getUsername(),
                request.endpoint(),
                request.keys().p256dh(),
                request.keys().auth());

        return ResponseEntity.ok(
                Map.of("message", "Push subscription saved"));
    }

    @PostMapping("/unsubscribe")
    public ResponseEntity<Map<String, String>> unsubscribe(
            @RequestBody UnsubscribeRequest request,
            @AuthenticationPrincipal UserDetails principal) {

        if (request == null || request.endpoint() == null
                || request.endpoint().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid subscription endpoint");
        }

        subscriptionService.deleteSubscription(
                principal.getUsername(),
                request.endpoint());

        return ResponseEntity.ok(
                Map.of("message", "Push subscription removed"));
    }

    public record SubscriptionRequest(
            String endpoint,
            SubscriptionKeys keys) {
    }

    public record SubscriptionKeys(
            String p256dh,
            String auth) {
    }

    public record UnsubscribeRequest(String endpoint) {
    }
}
