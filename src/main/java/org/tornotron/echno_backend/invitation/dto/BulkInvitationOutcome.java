package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "What a confirm did with a listed person. SENT: an invitation was recorded and its email queued. "
        + "ALREADY_MEMBER and ALREADY_INVITED: skipped, nothing sent (a retried confirm reports the rows it sent "
        + "the first time as ALREADY_INVITED). FAILED: the row has a problem, or the invitation could not be recorded.")
public enum BulkInvitationOutcome {
    SENT,
    ALREADY_MEMBER,
    ALREADY_INVITED,
    FAILED
}
