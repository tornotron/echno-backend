package org.tornotron.echno_backend.asset.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;
import java.time.LocalDate;

@Schema(description = "Payload to create or fully update a fixed asset in the organization's asset "
        + "register, such as a piece of heavy equipment or a vehicle.")
public record AssetCreationDto(
        @Schema(description = "Organization-assigned asset code.", example = "AST-0021")
        String assetId,

        @Schema(description = "Display name of the asset.", example = "JCB 3DX Backhoe Loader")
        @NotBlank
        String name,

        @Schema(description = "Free-text description of the asset.", example = "Backhoe loader used for excavation and material handling on site.")
        String description,

        @Schema(description = "Asset type, a kebab-case value defined by the frontend.", example = "heavy-equipment")
        String type,

        @Schema(description = "Asset category, a kebab-case value defined by the frontend.", example = "earthmoving")
        String category,

        @Schema(description = "Current lifecycle status, a kebab-case value defined by the frontend.", example = "in-use")
        String status,

        // The web sends the field as "condition"; the entity column is
        // "asset_condition" (condition is a SQL reserved word). Accept both.
        @Schema(description = "Physical condition of the asset. Accepted in the request body as either "
                + "\"assetCondition\" or \"condition\".", example = "good")
        @JsonAlias("condition")
        String assetCondition,

        @Schema(description = "Date the asset was purchased.", example = "2023-06-10")
        LocalDate purchaseDate,

        @Schema(description = "Purchase price of the asset.", example = "3500000.00")
        BigDecimal purchasePrice,

        @Schema(description = "Current book value of the asset.", example = "2800000.00")
        BigDecimal currentValue,

        @Schema(description = "Annual depreciation rate as a percentage.", example = "10.0")
        Double depreciationRate,

        @Schema(description = "Name of the person the asset is currently assigned to.", example = "Ravi Kumar")
        String assignedTo,

        @Schema(description = "Id of the employee the asset is currently assigned to, stored alongside the "
                + "name so the asset list can be filtered by assignee.", example = "18")
        Long assignedToId,

        @Schema(description = "Id of the project the asset is deployed on. Changing it records a "
                + "movement in the asset's ledger; the movement's reason comes from movementReason.",
                example = "5")
        Long assignedProjectId,

        @Schema(description = "Name of the project the asset is deployed on. Superseded by "
                + "assignedProjectId and kept only so a client that has not been updated yet does not "
                + "unassign an asset every time it saves one. Used only when assignedProjectId is "
                + "absent, and resolved by the same rule the reference migration used: per "
                + "organization, trimmed, case-insensitive, and only where exactly one project carries "
                + "the name. A name that resolves to nothing is refused rather than quietly clearing "
                + "the asset's project.",
                example = "Marina Heights Towers")
        String assignedProject,

        @Schema(description = "Manufacturer of the asset.", example = "JCB India")
        String manufacturer,

        @Schema(description = "Model name or number.", example = "3DX")
        String model,

        @Schema(description = "Manufacturer serial number.", example = "JCB3DX2023-0456")
        String serialNumber,

        @Schema(description = "Government registration number, for registered vehicles and equipment.", example = "KL-07-AB-1234")
        String registrationNumber,

        @Schema(description = "Date the manufacturer warranty expires.", example = "2026-06-10")
        LocalDate warrantyExpiry,

        @Schema(description = "Date the asset was last serviced.", example = "2026-07-01")
        LocalDate lastMaintenanceDate,

        @Schema(description = "Date the next scheduled service is due.", example = "2026-10-01")
        LocalDate nextMaintenanceDate,

        @Schema(description = "Date the insurance policy expires.", example = "2027-06-10")
        LocalDate insuranceExpiry,

        @Schema(description = "How often the asset is serviced.", example = "Quarterly")
        String maintenanceSchedule,

        @Schema(description = "Total hours the asset has been used.", example = "1250.5")
        Double usageHours,

        @Schema(description = "Maximum usage hours before the asset is due for major overhaul or replacement.", example = "10000.0")
        Double maxUsageHours,

        @Schema(description = "Fuel type the asset runs on.", example = "diesel")
        String fuelType,

        @Schema(description = "Name of the insurance provider.", example = "ICICI Lombard")
        String insuranceProvider,

        @Schema(description = "Insurance policy number.", example = "POL-887766")
        String policyNumber,

        @Schema(description = "Free-text notes about the asset.", example = "Hydraulic hose replaced during last service.")
        String notes,

        @Schema(description = "Id of the vendor the asset was purchased from.", example = "3")
        Long vendorId,

        @Schema(description = "Id of the storage location the asset is stored at. Changing it records a "
                + "movement in the asset's ledger.", example = "7")
        Long locationId,

        @Schema(description = "Why the asset is where this payload says it is. Recorded against the "
                + "movement this create or update appends to the asset's ledger. Optional here so the "
                + "existing asset form keeps working; when it is left out the entry says the movement "
                + "was recorded from an asset edit rather than inventing a reason. Prefer the dedicated "
                + "movements endpoint, which requires one.",
                example = "Mobilised to the Marina Heights site for the piling phase")
        String movementReason,

        @Schema(description = "When the asset actually moved, if that is not now. Recorded as the "
                + "movement date so a movement entered late still sits in the right place in the ledger.",
                example = "2026-08-20T09:00:00")
        java.time.LocalDateTime movedAt
) {
}
