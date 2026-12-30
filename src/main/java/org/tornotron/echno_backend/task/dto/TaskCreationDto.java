package org.tornotron.echno_backend.task.dto;

import lombok.Builder;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Payload to create a task under a project.
 *
 * <p>There is no creator field. The creator is the signed-in caller, stamped in
 * {@code TaskService.addTask}. It used to be a {@code creatorId} the caller sent, checked only
 * for naming an employee of the tenant, so anyone who could reach the endpoint could record a
 * task as having been set up by a colleague. Assigning work to somebody else is what
 * {@code assigneeIds} is for, and is unaffected. Clients that still send {@code creatorId} keep
 * working, because a property no payload declares is ignored rather than refused.
 */
@Schema(description = "Payload to create a task under a project. Sent as the JSON data part of the "
        + "multipart create request. The creator is taken from the signed-in session, not from the "
        + "request.")
@Builder(toBuilder = true)
public record TaskCreationDto(
        @Schema(description = "Short task title.", example = "Pour foundation slab, block A")
        @NotBlank(message = "title is required")
        @Size(min = 3, max = 255, message = "title must be between 3 and 255 characters")
        String title,

        @Schema(description = "Planned start of the task. Required.", example = "2026-09-05T08:00:00")
        @JsonFormat(shape = JsonFormat.Shape.STRING, lenient = OptBoolean.FALSE)
        @NotNull(message = "startDate is required")
        LocalDateTime startDate,

        @Schema(description = "Planned end of the task. Required, and not before startDate.", example = "2026-09-07T17:00:00")
        @JsonFormat(shape = JsonFormat.Shape.STRING, lenient = OptBoolean.FALSE)
        @NotNull(message = "endDate is required")
        LocalDateTime endDate,

        @Schema(description = "Longer description of the work to be done.",
                example = "Complete formwork, reinforcement and concrete pour for the block A raft.")
        String description,

        @Schema(description = "Id of the project the task belongs to.", example = "42")
        @NotNull(message = "projectId is required(type: Long)")
        Long projectId,

        /**
         * Optional. The service has always skipped an absent or empty list, so a task nobody is
         * assigned to yet is a state it supports; requiring the field contradicted that.
         */
        @Schema(description = "Ids of the employees assigned to the task. Optional; a task may start "
                + "with nobody assigned.", example = "[7, 9]")
        List<Long> assigneeIds,

        @Schema(description = "Id of the category the task is filed under.", example = "3")
        @NotNull(message = "categoryId is required(type: Long)")
        Long categoryId,

        /**
         * Optional. Free text: the form offers the category's sub-categories and also takes one typed
         * in by hand, so it is not checked against the list.
         */
        @Schema(nullable = true, description = "Sub-category within the work category, such as \"Excavation\" under "
                + "Earthwork. Either one of the category's sub-categories or free text. Optional; blank is "
                + "stored as none.", example = "Excavation")
        @Size(max = 255, message = "subCategory must be at most 255 characters")
        String subCategory,

        @Schema(description = "Initial completion of the task, as a percentage from 0 to 100.", example = "0")
        @NotNull(message = "progress is required(type: Double)")
        Double progress,

        /** Optional, on the same footing as the assignees: the service skips an absent or empty list. */
        @Schema(description = "Free-text tags applied to the task. Optional.",
                example = "[\"concrete\", \"structural\"]")
        List<String> tags,

        @Schema(description = "Initial task status.", example = "TODO")
        @NotBlank(message = "status is required")
        String status
) {
}
