package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The outcome of one apply call. {@code remaining} above zero means the call stopped at its batch
 * limit and a second call carries on from there; nothing applied is applied twice.
 */
@Schema(description = "Outcome of one apply call; remaining above zero means another call carries on.")
public record ApplyResultDto(int applied, int failed, long remaining) {
}
