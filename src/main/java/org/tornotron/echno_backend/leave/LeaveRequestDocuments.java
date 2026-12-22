package org.tornotron.echno_backend.leave;

import org.tornotron.echno_backend.common.dto.AttachmentOwner;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.leave.enums.HalfDayType;

import java.time.LocalDate;

/**
 * How a leave request's supporting documents (a medical certificate, a discharge summary) are
 * filed in the shared attachment store, and when a policy asks for one.
 *
 * <p>Files go under one owner type keyed by the request id, so the platform's upload, presign and
 * register plumbing works unchanged. The type is listed in
 * {@link AttachmentService#MODULE_ONLY_ENTITY_TYPES}, so the generic attachment endpoints refuse
 * it: those let any employee read or delete any record's files, and a medical certificate is
 * read only through {@link LeaveRequestDocumentService}, which checks who is asking.
 */
public final class LeaveRequestDocuments {

    public static final String ENTITY_TYPE = AttachmentService.LEAVE_REQUEST_ENTITY_TYPE;

    private LeaveRequestDocuments() {
    }

    public static AttachmentOwner ownerOf(Long requestId) {
        return AttachmentOwner.of(ENTITY_TYPE, requestId);
    }

    /** The storage folder a request's files go in; register checks keys against it. */
    public static String folderFor(Long requestId) {
        return ownerOf(requestId).folder() + "/requests/" + requestId;
    }

    /**
     * Whether a leave under this policy over these dates must carry a supporting document before
     * it is submitted.
     *
     * <p>Only when the policy sets {@code requiresAttachment}. With no
     * {@code attachmentRequiredAfterDays} every leave under it needs one; with N, a leave longer
     * than N days does. Length is the calendar span from start to end, weekends and holidays
     * included and half days counted as a half, because the setting reads as consecutive days off:
     * sick leave from Friday to Monday is four days whatever the policy charges for it.
     *
     * @return false for a null policy or dates, which nothing submittable has
     */
    public static boolean isRequired(LeavePolicy policy, LocalDate startDate, HalfDayType startType,
                                     LocalDate endDate, HalfDayType endType) {
        if (policy == null || !Boolean.TRUE.equals(policy.getRequiresAttachment())) {
            return false;
        }
        Integer afterDays = policy.getAttachmentRequiredAfterDays();
        if (afterDays == null) {
            return true;
        }
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            return false;
        }
        return LeaveRequestValidator.calendarDays(startDate, startType, endDate, endType) > afterDays;
    }

    /** {@link #isRequired(LeavePolicy, LocalDate, HalfDayType, LocalDate, HalfDayType)} for a saved request. */
    public static boolean isRequired(LeaveRequest request) {
        return request != null && isRequired(request.getLeavePolicy(), request.getStartDate(),
                request.getStartHalfDayType(), request.getEndDate(), request.getEndHalfDayType());
    }

    /** The refusal's wording, naming the document the policy asks for where it says. */
    static String missingDocumentMessage(LeavePolicy policy) {
        String note = policy.getSupportingDocumentNote();
        String what = note == null || note.isBlank() ? "a supporting document" : "a supporting document (" + note.trim() + ")";
        String length = policy.getAttachmentRequiredAfterDays() == null
                ? ""
                : " for leave longer than " + policy.getAttachmentRequiredAfterDays() + " day(s)";
        return policy.getLeaveTypeName() + " needs " + what + length + ".";
    }
}
