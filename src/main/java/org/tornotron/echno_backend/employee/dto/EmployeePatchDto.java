package org.tornotron.echno_backend.employee.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Map;

@Schema(description = "A single employee's partial update within a batch: the employee id and the map "
        + "of fields to change on them.")
public record EmployeePatchDto(
        @Schema(description = "Id of the employee to update.", example = "7")
        Long id,

        @Schema(description = "Field names to new values.", implementation = EmployeeUpdateFieldsDto.class)
        Map<String, Object> updates
) {
}
