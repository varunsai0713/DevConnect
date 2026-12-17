
package com.devconnect.backend.service;

import com.devconnect.backend.model.PushSubscription;
import com.devconnect.backend.model.User;
import com.devconnect.backend.repository.PushSubscriptionRepository;
import com.devconnect.backend.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class PushSubscriptionService {

    private final PushSubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;

    public PushSubscriptionService(
            PushSubscriptionRepository subscriptionRepository,
            UserRepository userRepository) {
        this.subscriptionRepository = subscriptionRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public PushSubscription saveSubscription(
            String username,
            String endpoint,
            String p256dh,
            String auth) {

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "User not found"));

        String cleanEndpoint = endpoint != null ? endpoint.trim() : "";
        String cleanP256dh = p256dh != null ? p256dh.trim() : "";
        String cleanAuth = auth != null ? auth.trim() : "";

        if (cleanEndpoint.isEmpty() || cleanP256dh.isEmpty() || cleanAuth.isEmpty()
                || (!cleanEndpoint.startsWith("https://") && !cleanEndpoint.startsWith("http://localhost"))) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid push subscription");
        }

        PushSubscription subscription = subscriptionRepository
                .findByEndpoint(cleanEndpoint)
                .orElseGet(PushSubscription::new);

        subscription.setUser(user);
        subscription.setEndpoint(cleanEndpoint);
        subscription.setP256dh(cleanP256dh);
        subscription.setAuth(cleanAuth);

        return subscriptionRepository.save(subscription);
    }

    @Transactional
    public void deleteSubscription(String username, String endpoint) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "User not found"));

        String cleanEndpoint = endpoint != null ? endpoint.trim() : "";
        if (cleanEndpoint.isEmpty()) {
            return;
        }

        subscriptionRepository.findByEndpoint(cleanEndpoint).ifPresent(subscription -> {
            if (subscription.getUser().getId().equals(user.getId())) {
                subscriptionRepository.delete(subscription);
            }
        });
    }

    @Transactional(readOnly = true)
    public List<PushSubscription> getSubscriptions(Long userId) {
        return subscriptionRepository.findByUserId(userId);
    }
}
