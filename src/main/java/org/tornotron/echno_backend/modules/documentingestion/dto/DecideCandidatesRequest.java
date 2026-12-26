package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "Review decisions on several candidates.")
public record DecideCandidatesRequest(@NotEmpty @Size(max = 500) List<@Valid CandidateDecision> decisions) {
}
