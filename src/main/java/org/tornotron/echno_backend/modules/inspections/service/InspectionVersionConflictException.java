package org.tornotron.echno_backend.modules.inspections.service;

import java.util.UUID;

/**
 * A save was made from a copy of the inspection that someone else has changed since (#1155).
 * Mapped to 409 by {@code InspectionsExceptionHandler}, with the version the caller sent and
 * the current one, so a client can tell the user to reload rather than retry blindly.
 */
public class InspectionVersionConflictException extends RuntimeException {

    private final UUID inspectionId;
    private final String inspectionNumber;
    private final Long sentVersion;
    private final Long currentVersion;

    public InspectionVersionConflictException(UUID inspectionId, String inspectionNumber,
                                              Long sentVersion, Long currentVersion) {
        super("Inspection " + inspectionNumber + " was changed by someone else after you opened it. "
                + "Reload it and make your change again.");
        this.inspectionId = inspectionId;
        this.inspectionNumber = inspectionNumber;
        this.sentVersion = sentVersion;
        this.currentVersion = currentVersion;
    }

    public UUID getInspectionId() {
        return inspectionId;
    }

    public String getInspectionNumber() {
        return inspectionNumber;
    }

    public Long getSentVersion() {
        return sentVersion;
    }

    public Long getCurrentVersion() {
        return currentVersion;
    }
}
