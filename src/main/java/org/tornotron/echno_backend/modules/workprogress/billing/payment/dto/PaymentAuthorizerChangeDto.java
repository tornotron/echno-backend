package org.tornotron.echno_backend.modules.workprogress.billing.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.UUID;

@Schema(description = "One change to a project's payment authorizer. A null employee on either side means none.")
public record PaymentAuthorizerChangeDto(
        @Schema(description = "Change id.")
        UUID id,
        @Schema(description = "Authorizer before, or null for none.", nullable = true)
        Long previousEmployeeId,
        @Schema(description = "Name of the authorizer before, or null.", nullable = true)
        String previousEmployeeName,
        @Schema(description = "New authorizer's employee id, or null for none.", nullable = true)
        Long employeeId,
        @Schema(description = "New authorizer's name, or null.", nullable = true)
        String employeeName,
        @Schema(description = "Who made the change.", nullable = true)
        String changedByName,
        @Schema(description = "Time of the change, site time (configured zone, Asia/Kolkata by default) without offset, not UTC.")
        LocalDateTime changedAt
) {}
