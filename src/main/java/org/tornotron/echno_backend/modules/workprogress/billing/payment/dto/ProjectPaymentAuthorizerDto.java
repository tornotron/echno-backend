package org.tornotron.echno_backend.modules.workprogress.billing.payment.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "Who authorizes payments on a project's bills, and the changes to that.")
public record ProjectPaymentAuthorizerDto(
        @Schema(description = "Id of the project.")
        Long projectId,
        @Schema(description = "Name of the project.", nullable = true)
        String projectName,
        @Schema(description = "Null when the project has none; its payments then wait.", nullable = true)
        Long employeeId,
        @Schema(description = "Authorizer's name, or null.", nullable = true)
        String employeeName,
        @Schema(description = "False when the employee named is no longer active, which leaves the project without one.")
        boolean active,
        @Schema(description = "Who set it, or null.", nullable = true)
        String setByName,
        @Schema(description = "Time the current authorizer was set, site time (configured zone, Asia/Kolkata by default) without offset, not UTC; null if never set.", nullable = true)
        LocalDateTime setAt,
        @Schema(description = "Whether the reader is this project's payment authorizer.")
        boolean readerIsAuthorizer,
        @Schema(description = "Whether the reader may name or change the authorizer: a system admin or a project manager.")
        boolean readerMayChange,
        @Schema(description = "Newest first, the latest 20.")
        List<PaymentAuthorizerChangeDto> changes
) {}
