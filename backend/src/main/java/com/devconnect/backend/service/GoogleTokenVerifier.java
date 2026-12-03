package com.devconnect.backend.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;

/**
 * Cryptographically verifies Google Identity Services (GIS) ID tokens (signature,
 * audience, issuer, expiry, and verified email) and extracts Google's stable subject ID (sub).
 */
@Component
public class GoogleTokenVerifier {

    public record GoogleUserProfile(String sub, String email, String fullName, String avatarUrl) {}

    private final NetHttpTransport httpTransport = new NetHttpTransport();
    private final GsonFactory jsonFactory = GsonFactory.getDefaultInstance();

    public GoogleUserProfile verifyIdToken(String idTokenCredential, String expectedClientId) {
        try {
            GoogleIdTokenVerifier verifier = new GoogleIdTokenVerifier.Builder(httpTransport, jsonFactory)
                    .setAudience(Collections.singletonList(expectedClientId))
                    .setIssuers(Arrays.asList("https://accounts.google.com", "accounts.google.com"))
                    .build();

            GoogleIdToken idToken = verifier.verify(idTokenCredential);
            if (idToken == null) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired Google credential.");
            }

            GoogleIdToken.Payload payload = idToken.getPayload();
            String sub = payload.getSubject();
            String email = payload.getEmail();
            boolean emailVerified = Boolean.TRUE.equals(payload.getEmailVerified());

            if (sub == null || sub.isBlank() || email == null || email.isBlank() || !emailVerified) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Google account email is not verified.");
            }

            String fullName = payload.get("name") instanceof String nameStr ? nameStr.trim() : "";
            if (fullName.isEmpty()) {
                fullName = email.split("@")[0];
            }
            String avatarUrl = payload.get("picture") instanceof String picStr ? picStr.trim() : "";

            return new GoogleUserProfile(sub.trim(), email.trim(), fullName, avatarUrl);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired Google credential.");
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unable to verify Google credential.");
        }
    }
}
