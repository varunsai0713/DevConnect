package com.devconnect.backend.dto;

import java.util.List;

public record PagedPeopleResponse(
        List<PublicUserProfileResponse> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean last) {
}
