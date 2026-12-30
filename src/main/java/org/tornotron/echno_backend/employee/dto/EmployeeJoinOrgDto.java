package org.tornotron.echno_backend.employee.dto;

import lombok.extern.jackson.Jacksonized;
import lombok.Builder;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

@Schema(description = "Employment details supplied when a user joins an organization as an employee.")
@Builder(toBuilder = true)
@Jacksonized
public record EmployeeJoinOrgDto(
    //    @NotBlank(message = "designation is required")
        @Schema(description = "Job title within the organization.", example = "Site Engineer")
        @Size(min = 3, max = 50, message = "designation must be between 3 and 50 characters")
        String designation,

    //    @NotBlank(message = "department is required")
        @Schema(description = "Department within the organization.", example = "Civil")
        @Size(min = 3, max = 50, message = "department must be between 3 and 50 characters")
        String department,

        @Schema(description = "Date the employee joined.", example = "2026-01-15T00:00:00")
        @JsonFormat(shape = JsonFormat.Shape.STRING, lenient = OptBoolean.FALSE)
        LocalDateTime joiningDate,

        @Schema(description = "Organization-assigned employee code.", example = "EMP-0042")
        String employeeId,

        @Schema(description = "Salary of the employee.", example = "65000.0")
        Double salary,

        @Schema(description = "Id of this employee's reporting manager. Required: a new employee must report to an "
                + "active employee of the same organization. The only exception is an organization with no active "
                + "employee yet: its first employee has nobody to report to and may be created without one.", example = "5")
        Long managerId,

        @Schema(description = "Id of the structured shift timing to assign to the employee.", example = "5")
        Long shiftTimingId,

        @Schema(description = "Employment status. Defaults to active.", example = "active")
        @NotBlank(message = "status is required")
        @Size(min = 3, max = 50, message = "status must be between 3 and 50 characters")
        @Enumerated(EnumType.STRING)
        String status,

        @Schema(description = "Full name of the employee.", example = "Ravi Kumar")
        String employeeName,

        @Schema(description = "Contact email address.", example = "ravi.kumar@example.com")
        String email,

        @Schema(description = "Contact phone number.", example = "9847012345")
        String phone
) {
    /** Values a field takes when the payload leaves it out. An explicit null stays null. */
    public static class EmployeeJoinOrgDtoBuilder {
        private String status = "active";
    }
}
