package org.tornotron.echno_backend.asset.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "A fixed asset in the organization's asset register, with its resolved vendor and storage location.")
public record AssetDto(
        @Schema(description = "Database id of the asset.", example = "12")
        Long id,

        @Schema(description = "Organization-assigned asset code.", example = "AST-0021")
        String assetId,

        @Schema(description = "Display name of the asset.", example = "JCB 3DX Backhoe Loader")
        String name,

        @Schema(description = "Free-text description of the asset.", example = "Backhoe loader used for excavation and material handling on site.")
        String description,

        @Schema(description = "Asset type, a kebab-case value defined by the frontend.", example = "heavy-equipment")
        String type,

        @Schema(description = "Asset category, a kebab-case value defined by the frontend.", example = "earthmoving")
        String category,

        @Schema(description = "Current lifecycle status, a kebab-case value defined by the frontend.", example = "in-use")
        String status,

        @Schema(description = "Physical condition of the asset.", example = "good")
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

        @Schema(description = "Id of the employee the asset is currently assigned to, if known.", example = "18")
        Long assignedToId,

        @Schema(description = "Id of the project the asset is currently deployed on, resolved from the "
                + "latest movement in the asset's ledger.", example = "5")
        Long assignedProjectId,

        @Schema(description = "Name of the project the asset is currently deployed on. Read-only and "
                + "derived: the referenced project's name where the asset names one, otherwise the "
                + "free text the asset carried before the project became a reference.",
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

        @Schema(description = "Name of the vendor the asset was purchased from.", example = "BuildTech Equipment Rentals")
        String vendorName,

        @Schema(description = "Id of the storage location the asset is stored at.", example = "7")
        Long locationId,

        @Schema(description = "Name of the storage location the asset is stored at.", example = "Kochi Yard")
        String locationName,

        @Schema(description = "Id of the site transfer the asset is in transit on: sent from one project "
                + "and not yet recorded as arriving at the other. Null when the asset is not in transit. "
                + "While it is set the asset cannot be moved any other way; receive or cancel the "
                + "transfer first.", example = "31", nullable = true)
        Long inTransitSiteTransferId,

        @Schema(description = "Number of the site transfer the asset is in transit on. Null when the "
                + "asset is not in transit.", example = "TRF-2026-000014", nullable = true)
        String inTransitSiteTransferNumber,

        @Schema(description = "Id of the organization that owns the asset.", example = "1")
        Long organizationId,

        @Schema(description = "Timestamp the asset record was created.", example = "2023-06-10T09:30:00")
        LocalDateTime createdAt,

        @Schema(description = "Timestamp the asset record was last updated.", example = "2026-07-01T14:15:00")
        LocalDateTime updatedAt
) {

    /** This asset as it reads while it is in transit on the given site transfer. */
    public AssetDto inTransitOn(Long transferId, String transferNumber) {
        return new AssetDto(
                id,
                assetId,
                name,
                description,
                type,
                category,
                status,
                assetCondition,
                purchaseDate,
                purchasePrice,
                currentValue,
                depreciationRate,
                assignedTo,
                assignedToId,
                assignedProjectId,
                assignedProject,
                manufacturer,
                model,
                serialNumber,
                registrationNumber,
                warrantyExpiry,
                lastMaintenanceDate,
                nextMaintenanceDate,
                insuranceExpiry,
                maintenanceSchedule,
                usageHours,
                maxUsageHours,
                fuelType,
                insuranceProvider,
                policyNumber,
                notes,
                vendorId,
                vendorName,
                locationId,
                locationName,
                transferId,
                transferNumber,
                organizationId,
                createdAt,
                updatedAt);
    }
}
