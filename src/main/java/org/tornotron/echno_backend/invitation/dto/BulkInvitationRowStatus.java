package org.tornotron.echno_backend.invitation.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Where a listed person stands before anything is sent. READY rows are the ones a confirm invites; "
        + "INVALID rows have a problem to fix in the sheet; ALREADY_MEMBER and ALREADY_INVITED rows are skipped.")
public enum BulkInvitationRowStatus {
    READY,
    INVALID,
    ALREADY_MEMBER,
    ALREADY_INVITED
}
