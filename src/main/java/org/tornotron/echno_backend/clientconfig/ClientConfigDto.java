package org.tornotron.echno_backend.clientconfig;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What an app needs before it signs in: the identity provider, the public client id each "
        + "app signs in with, and the oldest app versions this backend still serves.")
public record ClientConfigDto(
        @Schema(description = "The identity provider this backend runs on.", example = "workos")
        String provider,
        @Schema(description = "Sign-in client id per app.")
        ClientIds clientIds,
        @Schema(description = "Oldest app versions allowed.")
        MinimumVersions minimumVersions) {

    @Schema(description = "Public client ids. None of them is a secret.")
    public record ClientIds(
            @Schema(description = "Client id for the web app.", nullable = true) String web,
            @Schema(description = "Client id for the Android app.", nullable = true) String android,
            @Schema(description = "Client id for the iOS app.", nullable = true) String ios) {
    }

    @Schema(description = "The oldest app version allowed to sign in. Absent means any version.")
    public record MinimumVersions(
            @Schema(description = "Oldest Android app version allowed.", nullable = true, example = "2.4.0") String android,
            @Schema(description = "Oldest iOS app version allowed.", nullable = true, example = "2.4.0") String ios) {
    }
}
