package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "How a confirmed list went. COMPLETED: no row failed (rows skipped because the person is already "
        + "an employee or already invited do not count against it). PARTIAL: at least one row failed.")
public enum BulkInvitationImportStatus {
    COMPLETED,
    PARTIAL
}
