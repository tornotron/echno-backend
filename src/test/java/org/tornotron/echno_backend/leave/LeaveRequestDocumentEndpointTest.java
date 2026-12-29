package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.StoredFile;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.GlobalExceptionHandler;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.leave.enums.ApprovalAction;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.leave.mapper.LeaveRequestMapper;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who reaches a leave request's documents and which files are taken, over HTTP on the web path and
 * the mobile one. The approval chain is read by the real {@link LeaveApprovalService}.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeaveRequestDocumentEndpointTest {

    private static final String WEB = "/api/v1/leave-requests/web/request-id/42/attachments";
    private static final String MOBILE = "/api/v1/leave-requests/request-id/42/attachments";
    private static final Long ORG = 100L;
    private static final Long REQUEST = 42L;
    private static final Long APPLICANT = 7L;
    private static final Long APPROVER = 8L;
    private static final Long OUTSIDER = 11L;
    private static final String KEY = "leave/requests/42/abc-note.pdf";

    @Mock private LeaveRequestRepository requestRepository;
    @Mock private LeaveApprovalRepository approvalRepository;
    @Mock private AttachmentService attachmentService;
    @Mock private FileStorageService storage;
    @Mock private LeaveAccess leaveAccess;
    @Mock private CurrentEmployeeService currentEmployeeService;

    private LeaveRequest request;
    private MockMvc mvc;

    @BeforeEach
    void aDraftWithOneApprover() {
        TenantContext.setCurrentOrgId(ORG);
        request = new LeaveRequest();
        request.setId(REQUEST);
        request.setEmployee(employee(APPLICANT));
        request.setStatus(LeaveStatus.DRAFT);
        when(requestRepository.findByIdAndOrganization_Id(REQUEST, ORG)).thenReturn(Optional.of(request));
        LeaveApproval level = new LeaveApproval();
        level.setApprovalLevel(1);
        level.setApprover(employee(APPROVER));
        level.setAction(ApprovalAction.PENDING);
        when(approvalRepository.findByLeaveRequestIdOrderByApprovalLevelAsc(REQUEST)).thenReturn(List.of(level));

        LeaveApprovalService approvals = new LeaveApprovalService(approvalRepository, requestRepository,
                mock(LeaveBalanceRepository.class), mock(LeaveTransactionRepository.class),
                mock(EmployeeRepository.class), currentEmployeeService, leaveAccess,
                mock(LeaveCalendarService.class), mock(NotificationService.class), mock(LeaveRequestMapper.class),
                mock(LeaveRequestValidator.class), mock(AccessRoleHolders.class), LeaveCarryService.disabled(),
                mock(LeaveAccrualService.class));
        LeaveRequestDocumentService documents = new LeaveRequestDocumentService(
                requestRepository, attachmentService, storage, approvals, leaveAccess);
        mvc = MockMvcBuilders.standaloneSetup(
                        new LeaveRequestDocumentControllerWeb(documents), new LeaveRequestDocumentController(documents))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {WEB, MOBILE})
    void anEmployeeOutsideTheApprovalChainGetsA403(String path) throws Exception {
        signedInAs(OUTSIDER);

        mvc.perform(get(path)).andExpect(status().isForbidden());
        mvc.perform(multipart(path).file(pdf(3))).andExpect(status().isForbidden());
        mvc.perform(post(path + "/presign").contentType(MediaType.APPLICATION_JSON).content(presign("application/pdf", 3)))
                .andExpect(status().isForbidden());
        mvc.perform(post(path + "/register").contentType(MediaType.APPLICATION_JSON).content(register(KEY)))
                .andExpect(status().isForbidden());
        mvc.perform(delete(path + "/5")).andExpect(status().isForbidden());

        verifyNoInteractions(attachmentService);
    }

    @ParameterizedTest
    @CsvSource({WEB + ",7", WEB + ",8", MOBILE + ",7", MOBILE + ",8"})
    void theEmployeeAndTheirApproverGetAPageOfDocuments(String path, Long caller) throws Exception {
        signedInAs(caller);
        when(attachmentService.getAttachments(LeaveRequestDocuments.ENTITY_TYPE, REQUEST))
                .thenReturn(List.of(document(1L), document(2L), document(3L)));

        mvc.perform(get(path).param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(3))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
    }

    @Test
    void anApproverMayReadTheDocumentsButNotChangeThem() throws Exception {
        signedInAs(APPROVER);

        mvc.perform(multipart(WEB).file(pdf(3))).andExpect(status().isForbidden());
        mvc.perform(delete(WEB + "/5")).andExpect(status().isForbidden());

        verifyNoInteractions(attachmentService);
    }

    @Test
    void aSubmittedRequestTakesNoMoreDocuments() throws Exception {
        signedInAs(APPLICANT);
        request.setStatus(LeaveStatus.PENDING_APPROVAL);

        mvc.perform(multipart(WEB).file(pdf(3))).andExpect(status().isBadRequest());
        mvc.perform(delete(WEB + "/5")).andExpect(status().isBadRequest());

        verifyNoInteractions(attachmentService);
    }

    @ParameterizedTest
    @CsvSource({"application/pdf,10485760", "image/jpeg,1", "IMAGE/PNG,2048"})
    void aPdfJpegOrPngWithinTheLimitIsPresigned(String type, long size) throws Exception {
        signedInAs(APPLICANT);

        mvc.perform(post(WEB + "/presign").contentType(MediaType.APPLICATION_JSON).content(presign(type, size)))
                .andExpect(status().isOk());

        verify(attachmentService).presignUploads(any(), eq(LeaveRequestDocuments.ownerOf(REQUEST)), anyString());
    }

    @ParameterizedTest
    @CsvSource({"text/html,10", "image/svg+xml,10", "application/pdf,10485761", "application/pdf,0"})
    void anyOtherFileIsRefusedAtPresign(String type, long size) throws Exception {
        signedInAs(APPLICANT);

        mvc.perform(post(WEB + "/presign").contentType(MediaType.APPLICATION_JSON).content(presign(type, size)))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(attachmentService);
    }

    @Test
    void anyOtherFileIsRefusedOnTheDirectUpload() throws Exception {
        signedInAs(APPLICANT);

        mvc.perform(multipart(WEB).file(new MockMultipartFile("attachments", "note.html", "text/html", new byte[] {1})))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart(WEB).file(pdf(10 * 1024 * 1024 + 1))).andExpect(status().isBadRequest());

        verifyNoInteractions(attachmentService);
    }

    @Test
    void registerGoesByWhatIsStoredNotByWhatTheCallerSays() throws Exception {
        signedInAs(APPLICANT);
        // The body claims a three-byte PDF each time; storage knows better the first two.
        when(storage.describeObject(KEY))
                .thenReturn(Optional.of(new StoredFile(KEY, "application/pdf", 50L * 1024 * 1024)))
                .thenReturn(Optional.of(new StoredFile(KEY, "text/html", 3L)))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new StoredFile(KEY, "application/pdf", 4096L)));

        for (int refused = 0; refused < 3; refused++) {
            mvc.perform(post(WEB + "/register").contentType(MediaType.APPLICATION_JSON).content(register(KEY)))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(attachmentService);

        mvc.perform(post(WEB + "/register").contentType(MediaType.APPLICATION_JSON).content(register(KEY)))
                .andExpect(status().isCreated());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RegisterUploadRequest>> registered = ArgumentCaptor.forClass(List.class);
        verify(attachmentService).registerUploads(
                registered.capture(), eq(LeaveRequestDocuments.ownerOf(REQUEST)), anyString());
        assertThat(registered.getValue()).singleElement()
                .satisfies(file -> assertThat(file.fileSize()).as("the stored size").isEqualTo(4096L));
    }

    @Test
    void aKeyPresignedForAnotherRequestIsRefused() throws Exception {
        signedInAs(APPLICANT);

        mvc.perform(post(WEB + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(register("leave/requests/43/abc-note.pdf")))
                .andExpect(status().isBadRequest());

        verify(storage, never()).describeObject(anyString());
        verifyNoInteractions(attachmentService);
    }

    /** Signed in with the starting employee grants: leave at own scope only. */
    private void signedInAs(Long employeeId) {
        when(currentEmployeeService.currentEmployee()).thenReturn(Optional.of(employee(employeeId)));
        when(leaveAccess.acrossOrganization(anyString())).thenReturn(false);
        when(leaveAccess.allowsFor(anyString(), anyLong()))
                .thenAnswer(call -> employeeId.equals(call.getArgument(1)));
    }

    private static Employee employee(Long id) {
        Employee employee = new Employee();
        employee.setId(id);
        return employee;
    }

    private static AttachmentDto document(Long id) {
        return AttachmentDto.builder().id(id).build();
    }

    private static MockMultipartFile pdf(int size) {
        return new MockMultipartFile("attachments", "note.pdf", "application/pdf", new byte[size]);
    }

    private static String presign(String type, long size) {
        return "[{\"filename\":\"note.pdf\",\"contentType\":\"" + type + "\",\"fileSize\":" + size + "}]";
    }

    private static String register(String key) {
        return "[{\"key\":\"" + key + "\",\"filename\":\"note.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":3}]";
    }
}
