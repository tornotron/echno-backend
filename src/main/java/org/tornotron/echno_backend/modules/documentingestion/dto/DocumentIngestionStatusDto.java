package org.tornotron.echno_backend.modules.documentingestion.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What the web app reads to confirm the module is open to the caller's organization.
 *
 * @param moduleId The module id
 * @param version The module version
 */
@Schema(description = "Id and version of the document ingestion module.")
public record DocumentIngestionStatusDto(@Schema(description = "Module id.") String moduleId, @Schema(description = "Module version.") String version) {
}
