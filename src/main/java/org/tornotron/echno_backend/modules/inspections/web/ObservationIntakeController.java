package org.tornotron.echno_backend.modules.inspections.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.modules.inspections.InspectionsModule;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.modules.inspections.dtos.IntakeBatchRequest;
import org.tornotron.echno_backend.modules.inspections.api.IntakeBatchResponse;
import org.tornotron.echno_backend.modules.inspections.api.IntakeObservationRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.IntakeUploadPresignRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.IntakeUploadPresignResponse;
import org.tornotron.echno_backend.modules.inspections.dtos.IntakeUploadRegisterRequest;
import org.tornotron.echno_backend.modules.inspections.dtos.ObservationDto;
import org.tornotron.echno_backend.modules.inspections.service.ObservationBatchIntakeService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationIntakeUploadService;
import org.tornotron.echno_backend.modules.inspections.service.ObservationService;

/**
 * The one door for machine producers. A separate controller from the web one so its
 * authorization and, later, its rate limit can differ: the caller is a Keycloak
 * client-credentials service account per fleet or integration, placed in the organisation's
 * {@code observation-producer} role subgroup, and it sends the tenant header like any client.
 * A person may post here too with {@code inspections:intake-observations}, which the system
 * admin and the observation producer hold. See {@code InspectionSecurityService}.
 */
@RestController
@RequireSubscription(feature = InspectionsModule.FEATURE_KEY)
@RequestMapping("/api/v1/observations")
@RequiredArgsConstructor
@Tag(
        name = "Observation intake",
        description = "Machine producers post findings here: drones, ground robots, fixed cameras and "
                + "models, each authenticated as a service account of the organisation. Every finding "
                + "lands pending; a person reviews it through the inspections web endpoints. Idempotent "
                + "on the producer's externalRef."
)
public class ObservationIntakeController {

    private final ObservationService service;
    private final ObservationIntakeUploadService uploadService;
    private final ObservationBatchIntakeService batchService;

    @PostMapping("/intake")
    @PreAuthorize("@access.can('inspections', 'intake-observations') or @inspectionSecurity.isObservationProducerMachine()")
    @Operation(summary = "Post a machine observation",
            description = "Records the finding as pending review. A repeat with the same externalRef "
                    + "returns the row already recorded, with 200 instead of 201, and changes nothing.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Observation recorded, pending review"),
            @ApiResponse(responseCode = "200", description = "An observation with this externalRef already exists; returned unchanged"),
            @ApiResponse(responseCode = "400", description = "Validation failed, the source is HUMAN, a region is invalid, or an attachment is not one this producer may cite"),
            @ApiResponse(responseCode = "403", description = "Caller is neither a producer machine of the current tenant nor holds inspections:intake-observations, or the tenant is not entitled to the module"),
            @ApiResponse(responseCode = "404", description = "No spatial node with the given id in the project, or no attachment a region names in the organisation")
    })
    public ResponseEntity<ObservationDto> intake(@Valid @RequestBody IntakeObservationRequest req) {
        ObservationService.IntakeResult result = service.intake(req);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.observation());
    }

    @PostMapping("/intake/batch")
    @PreAuthorize("@access.can('inspections', 'intake-observations') or @inspectionSecurity.isObservationProducerMachine()")
    @Operation(summary = "Post many machine observations",
            description = "1 to 100 items, body up to 2 MB, each through the same path as a single intake and each "
                    + "in its own transaction, so one bad item never rolls back the others. The response says what "
                    + "happened to each. A repeat of an externalRef answers EXISTING and does not compare the payload.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Per-item results returned, whether or not every item was stored"),
            @ApiResponse(responseCode = "400", description = "The envelope is empty or over its limits, or the body is not readable; nothing was written"),
            @ApiResponse(responseCode = "403", description = "Caller is neither a producer machine of the current tenant nor holds inspections:intake-observations, or the tenant is not entitled to the module")
    })
    public IntakeBatchResponse intakeBatch(@Valid @RequestBody IntakeBatchRequest req) {
        return batchService.intakeAll(req.items(), null);
    }

    @PostMapping("/intake/evidence/presign")
    @PreAuthorize("@access.can('inspections', 'intake-observations') or @inspectionSecurity.isObservationProducerMachine()")
    @Operation(summary = "Presign the images a producer detected on",
            description = "Step one of the direct-to-storage path. JPEG, PNG or WebP, up to 25 MB each and 20 per "
                    + "call. Returns an uploadId to send back when registering the files.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Presigned upload URLs returned"),
            @ApiResponse(responseCode = "400", description = "Too many files, a duplicate, an unsupported type or a file over the limit"),
            @ApiResponse(responseCode = "403", description = "Caller is neither a producer machine of the current tenant nor holds inspections:intake-observations, or the tenant is not entitled to the module"),
            @ApiResponse(responseCode = "404", description = "No such project in the organisation")
    })
    public IntakeUploadPresignResponse presignEvidence(@Valid @RequestBody IntakeUploadPresignRequest req) {
        return uploadService.presign(req);
    }

    @PostMapping("/intake/evidence/register")
    @PreAuthorize("@access.can('inspections', 'intake-observations') or @inspectionSecurity.isObservationProducerMachine()")
    @Operation(summary = "Register the images a producer uploaded",
            description = "Step two of the direct-to-storage path: confirms the keys once each object is verified "
                    + "present in storage. A region or evidenceRefs entry on intake can then name the attachment. An "
                    + "upload no finding references is deleted after 7 days.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Images registered"),
            @ApiResponse(responseCode = "400", description = "A referenced object is missing from storage, or its key was not presigned for this upload"),
            @ApiResponse(responseCode = "403", description = "Caller is neither a producer machine of the current tenant nor holds inspections:intake-observations, or the tenant is not entitled to the module"),
            @ApiResponse(responseCode = "404", description = "No upload with this id for this producer")
    })
    public ResponseEntity<List<AttachmentDto>> registerEvidence(@Valid @RequestBody IntakeUploadRegisterRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(uploadService.register(req));
    }
}
