package com.devconnect.backend.service;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Collections;

/**
 * Storage abstraction for private direct-message attachments.
 * Supports local filesystem storage (development/tests) and private Google Cloud Storage
 * via Application Default Credentials on Cloud Run (production/staging).
 */
@Service
public class AttachmentStorageService {

    public static final String PROVIDER_LOCAL = "LOCAL";
    public static final String PROVIDER_GCS = "GCS";
    private static final String GCS_SCOPE = "https://www.googleapis.com/auth/devstorage.read_write";

    private final String configuredProvider;
    private final Path localRootDir;
    private final String gcsBucket;
    private final HttpClient httpClient;

    public AttachmentStorageService(
            @Value("${app.attachments.storage-provider:local}") String configuredProvider,
            @Value("${app.attachments.local-dir:./data/attachments}") String localDir,
            @Value("${app.attachments.gcs-bucket:}") String gcsBucket) {
        this.configuredProvider = "gcs".equalsIgnoreCase(configuredProvider) ? PROVIDER_GCS : PROVIDER_LOCAL;
        this.localRootDir = resolveLocalRoot(localDir);
        this.gcsBucket = gcsBucket != null ? gcsBucket.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public String getActiveProvider() {
        return configuredProvider;
    }

    public String store(String objectKey, InputStream data, String contentType) {
        String safeKey = validateObjectKey(objectKey);
        if (PROVIDER_GCS.equals(configuredProvider)) {
            storeToGcs(safeKey, data, contentType);
            return PROVIDER_GCS;
        }
        storeLocally(safeKey, data);
        return PROVIDER_LOCAL;
    }

    public InputStream load(String provider, String objectKey) {
        String safeKey = validateObjectKey(objectKey);
        String effectiveProvider = StringUtils.hasText(provider) ? provider.trim().toUpperCase() : configuredProvider;
        if (PROVIDER_GCS.equals(effectiveProvider)) {
            return loadFromGcs(safeKey);
        }
        return loadLocally(safeKey);
    }

    public void deleteQuietly(String provider, String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            return;
        }
        try {
            String safeKey = validateObjectKey(objectKey);
            String effectiveProvider = StringUtils.hasText(provider) ? provider.trim().toUpperCase() : configuredProvider;
            if (PROVIDER_GCS.equals(effectiveProvider)) {
                deleteFromGcs(safeKey);
            } else {
                Path target = resolveSafeLocalPath(safeKey);
                Files.deleteIfExists(target);
            }
        } catch (Exception ignored) {
            // Best-effort cleanup
        }
    }

    private void storeLocally(String safeKey, InputStream data) {
        try {
            Path target = resolveSafeLocalPath(safeKey);
            Files.createDirectories(target.getParent());
            Files.copy(data, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to save attachment locally.");
        }
    }

    private InputStream loadLocally(String safeKey) {
        Path target = resolveSafeLocalPath(safeKey);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment file not found.");
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to read attachment file.");
        }
    }

    private void storeToGcs(String safeKey, InputStream data, String contentType) {
        requireGcsBucketConfigured();
        try {
            byte[] bytes = data.readAllBytes();
            String token = getGcsAccessToken();
            String encodedKey = URLEncoder.encode(safeKey, StandardCharsets.UTF_8);
            String uploadUrl = String.format(
                    "https://storage.googleapis.com/upload/storage/v1/b/%s/o?uploadType=media&name=%s",
                    URLEncoder.encode(gcsBucket, StandardCharsets.UTF_8),
                    encodedKey);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(uploadUrl))
                    .timeout(Duration.ofMinutes(2))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", StringUtils.hasText(contentType) ? contentType : "application/octet-stream")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Cloud Storage rejected attachment upload (status " + response.statusCode() + ").");
            }
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to upload attachment to Cloud Storage.");
        }
    }

    private InputStream loadFromGcs(String safeKey) {
        requireGcsBucketConfigured();
        try {
            String token = getGcsAccessToken();
            String encodedKey = URLEncoder.encode(safeKey, StandardCharsets.UTF_8);
            String downloadUrl = String.format(
                    "https://storage.googleapis.com/storage/v1/b/%s/o/%s?alt=media",
                    URLEncoder.encode(gcsBucket, StandardCharsets.UTF_8),
                    encodedKey);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(downloadUrl))
                    .timeout(Duration.ofMinutes(2))
                    .header("Authorization", "Bearer " + token)
                    .GET()
                    .build();

            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() == 404) {
                closeQuietly(response.body());
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment object not found.");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                closeQuietly(response.body());
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Cloud Storage returned error " + response.statusCode() + " when fetching attachment.");
            }
            return response.body();
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to retrieve attachment from Cloud Storage.");
        }
    }

    private void deleteFromGcs(String safeKey) throws IOException, InterruptedException {
        if (!StringUtils.hasText(gcsBucket)) {
            return;
        }
        String token = getGcsAccessToken();
        String encodedKey = URLEncoder.encode(safeKey, StandardCharsets.UTF_8);
        String deleteUrl = String.format(
                "https://storage.googleapis.com/storage/v1/b/%s/o/%s",
                URLEncoder.encode(gcsBucket, StandardCharsets.UTF_8),
                encodedKey);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(deleteUrl))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .DELETE()
                .build();
        httpClient.send(request, HttpResponse.BodyHandlers.discarding());
    }

    protected String getGcsAccessToken() throws IOException {
        GoogleCredentials credentials = GoogleCredentials.getApplicationDefault()
                .createScoped(Collections.singletonList(GCS_SCOPE));
        credentials.refreshIfExpired();
        AccessToken accessToken = credentials.getAccessToken();
        if (accessToken == null || !StringUtils.hasText(accessToken.getTokenValue())) {
            accessToken = credentials.refreshAccessToken();
        }
        return accessToken.getTokenValue();
    }

    private void requireGcsBucketConfigured() {
        if (!StringUtils.hasText(gcsBucket)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Attachment storage bucket (GCS_ATTACHMENTS_BUCKET) is not configured.");
        }
    }

    private Path resolveLocalRoot(String dir) {
        String resolved = dir != null ? dir.trim() : "./data/attachments";
        if (resolved.startsWith("~/") || resolved.startsWith("~\\")) {
            resolved = Paths.get(System.getProperty("user.home"), resolved.substring(2)).toString();
        }
        return Paths.get(resolved).toAbsolutePath().normalize();
    }

    private Path resolveSafeLocalPath(String safeKey) {
        Path resolved = localRootDir.resolve(safeKey).normalize();
        if (!resolved.startsWith(localRootDir)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid attachment storage path.");
        }
        return resolved;
    }

    private String validateObjectKey(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Attachment storage key is missing.");
        }
        String trimmed = objectKey.trim().replace('\\', '/');
        if (trimmed.startsWith("/") || trimmed.contains("..") || trimmed.contains("\0")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid attachment storage key.");
        }
        return trimmed;
    }

    private void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // Ignore
            }
        }
    }
}
