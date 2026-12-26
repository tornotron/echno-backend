package org.tornotron.echno_backend.employee.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.tornotron.echno_backend.employee.enums.EmployeeStatus;

/**
 * A minimal, non-sensitive projection of an employee for populating pickers
 * (assignee, inspector, payee, ...). It carries only what a dropdown needs to
 * display, identify and filter an employee (including active/inactive status), so
 * it can stay readable by any tenant member while the full {@link EmployeeDto}
 * (contact details, salary, personal data) is restricted to management roles.
 */
@Schema(description = "The short form of an employee, for pickers.")
public record EmployeeLookupDto(
        @Schema(description = "Numeric employee record id.")
        Long id,
        @Schema(description = "Employee code shown to users.")
        String employeeId,
        @Schema(description = "Name of the employee.")
        String employeeName,
        @Schema(description = "Job title.")
        String designation,
        @Schema(description = "Employment status.")
        EmployeeStatus status,
        @Schema(description = "Id of the owning organisation.")
        Long organizationId
) {
}
