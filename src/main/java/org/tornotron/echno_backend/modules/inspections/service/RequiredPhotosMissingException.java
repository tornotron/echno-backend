package org.tornotron.echno_backend.modules.inspections.service;

import java.util.List;
import java.util.UUID;

/**
 * A submission was refused because check points that require a photo have none.
 * Carries the items so the response can point at them, the same way
 * {@link ChecklistIncompleteException} does for unanswered check points.
 *
 * <p>Mapped to 422 by {@code InspectionsExceptionHandler}: the payload is well
 * formed and the move is part of the lifecycle; the record is missing evidence.
 */
public class RequiredPhotosMissingException extends RuntimeException {

    /** How many items the message spells out before it says "and N more". */
    private static final int NAMED_IN_MESSAGE = 5;

    private final UUID inspectionId;
    private final String inspectionNumber;
    private final List<MissingPhotoCheckItem> items;

    public RequiredPhotosMissingException(UUID inspectionId, String inspectionNumber,
                                          List<MissingPhotoCheckItem> items) {
        super(describe(inspectionNumber, items));
        this.inspectionId = inspectionId;
        this.inspectionNumber = inspectionNumber;
        this.items = List.copyOf(items);
    }

    public UUID getInspectionId() {
        return inspectionId;
    }

    public String getInspectionNumber() {
        return inspectionNumber;
    }

    /** The check points missing a required photo, in checklist order. Never empty. */
    public List<MissingPhotoCheckItem> getItems() {
        return items;
    }

    private static String describe(String inspectionNumber, List<MissingPhotoCheckItem> items) {
        StringBuilder sb = new StringBuilder("Inspection ")
                .append(inspectionNumber == null ? "" : inspectionNumber)
                .append(" cannot be submitted: ")
                .append(items.size())
                .append(items.size() == 1 ? " check point needs" : " check points need")
                .append(" a photo. Add at least one photo to each: ");
        int named = Math.min(items.size(), NAMED_IN_MESSAGE);
        for (int i = 0; i < named; i++) {
            if (i > 0) {
                sb.append("; ");
            }
            sb.append(items.get(i).label());
        }
        if (items.size() > named) {
            sb.append("; and ").append(items.size() - named).append(" more");
        }
        return sb.append('.').toString();
    }

    /**
     * One check point that requires a photo and has none.
     *
     * @param index      Its position in the submitted checklist, from zero.
     * @param id         The stored id of the check point at that position, when the payload
     *                   carried the checklist back at the same length; null otherwise.
     * @param category   The grouping the check point sits under.
     * @param checkPoint What was being checked.
     */
    public record MissingPhotoCheckItem(int index, UUID id, String category, String checkPoint) {

        /** "Category / check point", for a message. */
        public String label() {
            String cat = category == null || category.isBlank() ? "Uncategorised" : category;
            String point = checkPoint == null || checkPoint.isBlank() ? "check point " + (index + 1) : checkPoint;
            return cat + " / " + point;
        }
    }
}
