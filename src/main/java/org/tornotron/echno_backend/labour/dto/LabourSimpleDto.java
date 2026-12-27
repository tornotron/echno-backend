package org.tornotron.echno_backend.labour.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "A terse view of a labour record, returned after creation, without the resolved project relation expanded beyond its name and id.")
public record LabourSimpleDto(
        @Schema(description = "Database id of the labour record.", example = "18")
        Long id,

        @Schema(description = "Organization-assigned labour code.", example = "LAB-0087")
        String labourId,

        @Schema(description = "Id of the organization the worker belongs to.", example = "1")
        Long organizationId,

        @Schema(description = "Name of the organization the worker belongs to.", example = "Riverside Builders")
        String organizationName,

        @Schema(description = "Full name of the worker.", example = "Suresh Pillai")
        String fullName,

        @Schema(description = "Contact email address.", example = "suresh.pillai@example.com")
        String email,

        @Schema(description = "Postal address of the worker.", example = "12 Kaloor, Kochi")
        String address,

        @Schema(description = "Ten-digit contact phone number.", example = "9847098470")
        String phoneNumber,

        @Schema(description = "Name of the emergency contact.", example = "Latha Pillai")
        String emergencyContactName,

        @Schema(description = "Ten-digit phone number of the emergency contact.", example = "9846012345")
        String emergencyContactNumber,

        @Schema(description = "Trade or skill specialization.", example = "Bar Bender")
        String specialization,

        @Schema(description = "Employment arrangement.", example = "DAILY_WAGE")
        String employmentType,

        @Schema(description = "Skill level.", example = "SKILLED")
        String skillLevel,

        @Schema(description = "Employment status.", example = "ACTIVE")
        String status,

        @Schema(description = "Date the worker joined.", example = "2026-01-15")
        LocalDate joiningDate,

        @Schema(description = "Name of the project the worker is currently assigned to.", example = "Marina Heights Towers")
        String currentProjectName,

        @Schema(description = "Id of the project the worker is currently assigned to.", example = "4")
        String currentProjectId,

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
