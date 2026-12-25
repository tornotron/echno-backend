package org.tornotron.echno_backend.modules.inspections.web;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.tornotron.echno_backend.modules.inspections.api.IntakeRejectedException;
import org.tornotron.echno_backend.modules.inspections.service.ChecklistIncompleteException;
import org.tornotron.echno_backend.modules.inspections.service.InspectionVersionConflictException;
import org.tornotron.echno_backend.modules.inspections.service.RequiredPhotosMissingException;

import java.time.LocalDateTime;

/**
 * Ordered ahead of the global handler, whose catch-all would otherwise turn a
 * refused submission into a 500.
 *
 * <p>The body is RFC 7807 with the legacy {@code message} key the clients read,
 * plus the structured list: {@code unansweredItems} is what the client points at,
 * and {@code detail} is the sentence for the client that does not.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InspectionsExceptionHandler {

    public static final String TITLE = "Checklist Incomplete";
    public static final String PHOTOS_MISSING_TITLE = "Photos Missing";

    @ExceptionHandler(ChecklistIncompleteException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleChecklistIncomplete(ChecklistIncompleteException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        pd.setTitle(TITLE);
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("timestamp", LocalDateTime.now());
        pd.setProperty("inspectionId", ex.getInspectionId());
        pd.setProperty("inspectionNumber", ex.getInspectionNumber());
        pd.setProperty("unansweredCount", ex.getItems().size());
        pd.setProperty("unansweredItems", ex.getItems());
        return pd;
    }

    /**
     * A submission with check points that require a photo and have none. Same shape as the
     * unanswered refusal, with the list under {@code missingPhotoItems}.
     */
    @ExceptionHandler(RequiredPhotosMissingException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public ProblemDetail handleRequiredPhotosMissing(RequiredPhotosMissingException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
        pd.setTitle(PHOTOS_MISSING_TITLE);
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("timestamp", LocalDateTime.now());
        pd.setProperty("inspectionId", ex.getInspectionId());
        pd.setProperty("inspectionNumber", ex.getInspectionNumber());
        pd.setProperty("missingPhotoCount", ex.getItems().size());
        pd.setProperty("missingPhotoItems", ex.getItems());
        return pd;
    }

    /**
     * A save made from an out-of-date copy (#1155). The client reloads the inspection, which
     * carries the current version, and applies the change again.
     */
    @ExceptionHandler(InspectionVersionConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ProblemDetail handleVersionConflict(InspectionVersionConflictException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
        pd.setTitle("Inspection Changed");
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("timestamp", LocalDateTime.now());
        pd.setProperty("inspectionId", ex.getInspectionId());
        pd.setProperty("inspectionNumber", ex.getInspectionNumber());
        pd.setProperty("sentVersion", ex.getSentVersion());
        pd.setProperty("currentVersion", ex.getCurrentVersion());
        return pd;
    }

    /** A machine finding refused with a stable code, so a producer can act on it without reading prose. */
    @ExceptionHandler(IntakeRejectedException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIntakeRejected(IntakeRejectedException ex) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
        pd.setTitle("Observation Refused");
        pd.setProperty("message", ex.getMessage());
        pd.setProperty("timestamp", LocalDateTime.now());
        pd.setProperty("code", ex.getCode());
        pd.setProperty("field", ex.getField());
        return pd;
    }
}
