package org.tornotron.echno_backend.leave.enums;

public enum NotificationType {
    LEAVE_REQUEST_SUBMITTED,
    LEAVE_PENDING_APPROVAL,
    LEAVE_APPROVED,
    LEAVE_REJECTED,
    LEAVE_CANCELLED,
    LEAVE_BALANCE_LOW,
    LEAVE_REMINDER,
    APPROVAL_DELEGATED,

    /**
     * A material has reached its reorder level on a project, and somebody who can act on it is
     * being told once.
     *
     * <p>The first constant here that is not about leave. The enum is named for the subsystem
     * rather than for leave, the column is {@code VARCHAR(50)}, and nothing reads the constants
     * as a closed leave-shaped set, so this costs a line rather than a migration.
     */
    MATERIAL_LOW_STOCK,

    /**
     * A reversal of a site transfer, purchase order or goods receipt was approved. Sent to the
     * store keepers of every store that has stock to put back, and to the requester.
     */
    DOCUMENT_REVERSAL_APPROVED,

    /** A reversal request was refused. Sent to the requester with the approver's reason. */
    DOCUMENT_REVERSAL_REJECTED,

    /** Somebody asked to change the address they sign in with. Sent to the System Admins. */
    EMAIL_CHANGE_REQUESTED,

    /** A System Admin approved a sign-in email change. Sent to the person who asked. */
    EMAIL_CHANGE_APPROVED,

    /** A System Admin refused a sign-in email change, with the reason. Sent to the person who asked. */
    EMAIL_CHANGE_REJECTED,

    /** An approved sign-in email change could not be made at the sign-in provider. Sent to the person. */
    EMAIL_CHANGE_FAILED,

    /** A client or owner left a remark on a task, inspection or bill. Sent to the person responsible for it. */
    CLIENT_REMARK_RAISED,

    /** A client remark was resolved, with the note on how. Sent to the client who left it. */
    CLIENT_REMARK_RESOLVED
}
