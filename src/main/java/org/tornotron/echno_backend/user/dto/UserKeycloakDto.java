package org.tornotron.echno_backend.user.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

public record UserKeycloakDto(
        String userName,

        String emailId,

        String password,

        String firstName,

        String lastName,

        @JsonProperty("admin")
        boolean isAdmin
) {
}
