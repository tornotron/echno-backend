package org.tornotron.echno_backend.storageLocation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.storageLocation.enums.StorageLocationType;

@Schema(description = "Storage location where inventory is held, such as a site store, a central "
        + "warehouse or a godown.")
public record StorageLocationDto(
        @Schema(description = "Id of the storage location.", example = "18")
        Long id,

        @Schema(description = "Name of the storage location.", example = "Central Warehouse - Chennai")
        String locationName,

        @Schema(description = "Type of storage location.", example = "WAREHOUSE")
        StorageLocationType locationType,

        @Schema(description = "Postal address of the storage location.", example = "Plot 14, Ambattur Industrial Estate, Chennai")
        String address,

        @Schema(description = "Id of the project this location serves, if any.", example = "12")
        Long projectId,

        @Schema(description = "Name of the project this location serves, if any.", example = "Riverside Towers - Site B")
        String projectName,

        @Schema(description = "Storage capacity, free text since units vary by material.", example = "5000 sq ft")
        String capacity,

        @Schema(description = "Whether the storage location is currently active.", example = "true")
        @JsonProperty("active")
        boolean isActive,

        @Schema(description = "Count of distinct items currently stocked at this location.", example = "42")
        Long storageItemsCount,

        @Schema(description = "Latitude of the storage location.", example = "13.0827")
        Float latitude,

        @Schema(description = "Longitude of the storage location.", example = "80.2707")
        Float longitude
) {
}
