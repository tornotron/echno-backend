package org.tornotron.echno_backend.labour.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import org.tornotron.echno_backend.labour.enums.EmploymentType;
import org.tornotron.echno_backend.labour.enums.SkillLevel;
import org.tornotron.echno_backend.labour.enums.Status;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "Payload to partially update a labour record. Only the fields supplied in the request are changed; the rest are left as they are.")
public record LabourUpdateDto(
        @Schema(description = "Organization-assigned labour code.", example = "LAB-0087")
        @Size(max = 15, message = "must not exceed 15 characters")
        String labourID,

        @Schema(description = "Full name of the worker.", example = "Suresh Pillai")
        @Size(max = 255, message = "must not exceed 255 characters")
        String fullName,

        @Schema(description = "Contact email address.", example = "suresh.pillai@example.com")
        @Email
        @Size(max = 255, message = "must not exceed 255 characters")
        String email,

        @Schema(description = "Postal address of the worker.", example = "12 Kaloor, Kochi")
        @Size(max = 255, message = "must not exceed 255 characters")
        String address,

        @Schema(description = "Ten-digit contact phone number.", example = "9847098470")
        @Size(max = 255, message = "must not exceed 255 characters")
        String phoneNumber,

        @Schema(description = "Name of the emergency contact.", example = "Latha Pillai")
        @Size(max = 255, message = "must not exceed 255 characters")
        String emergencyContactName,

        @Schema(description = "Ten-digit phone number of the emergency contact.", example = "9846012345")
        @Size(max = 255, message = "must not exceed 255 characters")
        String emergencyContactPhone,

        @Schema(description = "Trade or skill specialization.", example = "Bar Bender")
        @Size(max = 255, message = "must not exceed 255 characters")
        String specialization,

        @Schema(description = "Employment arrangement.", example = "DAILY_WAGE")
        EmploymentType employmentType,

        @Schema(description = "Skill level.", example = "SKILLED")
        SkillLevel skillLevel,

        @Schema(description = "Employment status.", example = "ACTIVE")
        Status status,

        @Schema(description = "Date the worker joined. Must be in the past.", example = "2026-01-15")
        @Past(message = "joiningDate must be in the past")
        LocalDate joiningDate,

        @Schema(description = "Id of the project the worker is currently assigned to.", example = "4")
        Long currentProjectId,

        @Schema(description = "Daily wage rate.", example = "850.00")
        BigDecimal dailyRate,

        @Schema(description = "Overtime rate per hour.", example = "120.00")
        BigDecimal overTimeRate,

        @Schema(description = "Bank account number for wage payment.", example = "50100234567890")
        String bankAccountNumber,

        @Schema(description = "Name of the bank.", example = "State Bank of India")
        String bankName,

        @Schema(description = "Bank IFSC code.", example = "SBIN0001234")
        String ifscCode,

        @Schema(description = "Free-text notes about the worker.", example = "Certified for tower crane rigging support.")
        String additionalNotes
) {
}
