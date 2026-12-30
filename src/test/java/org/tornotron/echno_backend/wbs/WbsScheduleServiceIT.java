package org.tornotron.echno_backend.wbs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.tornotron.echno_backend.modules.access.matrix.service.MatrixRoleHolders;
import org.tornotron.echno_backend.attendance.mapper.ShiftTimingMapperImpl;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.employee.mapper.EmployeeMapperImpl;
import org.tornotron.echno_backend.wbs.dto.WbsDependencyCreationDto;
import org.tornotron.echno_backend.wbs.dto.WbsDependencyDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementCreationDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementUpdateDto;
import org.tornotron.echno_backend.wbs.dto.WbsMoveDto;
import org.tornotron.echno_backend.wbs.dto.WbsScheduleDto;
import org.tornotron.echno_backend.wbs.enums.WbsDependencyType;
import org.tornotron.echno_backend.wbs.mapper.WbsElementMapperImpl;

/**
 * The schedule side of work progress inspection on the real migration: dependencies (no loops, no
 * crossing projects or tenants, nothing rescheduled), milestones, the responsible party and the
 * one-read schedule with its delay.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({WbsElementService.class, WbsElementMapperImpl.class, EmployeeMapperImpl.class, MatrixRoleHolders.class, ShiftTimingMapperImpl.class,
        ScheduleIntegrationSupport.FixedClocks.class, org.tornotron.echno_backend.support.StaffReaderView.class})
class WbsScheduleServiceIT extends ScheduleIntegrationSupport {

    private static final LocalDate SEP_1 = LocalDate.of(2026, 9, 1);
    private static final LocalDate SEP_10 = LocalDate.of(2026, 9, 10);

    @Test
    void aDependencyIsRecordedAndMovesNoDate() {
        WbsElementDto footings = activity(projectAId, "1", null, SEP_1, SEP_10);
        WbsElementDto columns = activity(projectAId, "2", null, SEP_10.plusDays(1), SEP_10.plusDays(20));

        WbsDependencyDto link = wbs.addDependency(projectAId,
                new WbsDependencyCreationDto(footings.id(), columns.id(), null, 2));

        assertThat(link.type()).isEqualTo(WbsDependencyType.FS);
        assertThat(link.lagDays()).isEqualTo(2);
        WbsScheduleDto schedule = wbs.getSchedule(projectAId);
        assertThat(schedule.dependencies()).extracting(WbsDependencyDto::predecessorWbsCode, WbsDependencyDto::successorWbsCode)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("1", "2"));
        assertThat(schedule.activities()).filteredOn(a -> a.wbsCode().equals("2"))
                .singleElement().satisfies(a -> assertThat(a.startDate()).isEqualTo(SEP_10.plusDays(1)));

        wbs.removeDependency(projectAId, link.id());
        assertThat(wbs.getSchedule(projectAId).dependencies()).isEmpty();
    }

    @Test
    void aLinkThatWouldCloseALoopOrRepeatIsRefused() {
        Long a = activity(projectAId, "1", null, SEP_1, SEP_10).id();
        Long b = activity(projectAId, "2", null, SEP_1, SEP_10).id();
        Long c = activity(projectAId, "3", null, SEP_1, SEP_10).id();
        wbs.addDependency(projectAId, new WbsDependencyCreationDto(a, b, WbsDependencyType.FS, 0));
        wbs.addDependency(projectAId, new WbsDependencyCreationDto(b, c, WbsDependencyType.SS, 0));

        assertThatThrownBy(() -> wbs.addDependency(projectAId, new WbsDependencyCreationDto(c, a, null, null)))
                .as("c before a closes a -> b -> c -> a")
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> wbs.addDependency(projectAId, new WbsDependencyCreationDto(a, a, null, null)))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> wbs.addDependency(projectAId, new WbsDependencyCreationDto(a, b, null, null)))
                .isInstanceOf(DuplicateResourceException.class);
    }

    @Test
    void aLinkStaysInsideOneProjectAndOneTenant() {
        Long a = activity(projectAId, "1", null, SEP_1, SEP_10).id();
        Long otherProject = activity(projectA2Id, "1", null, SEP_1, SEP_10).id();
        Long foreign = asTenant(orgBId, () -> activity(projectBId, "1", null, SEP_1, SEP_10).id());

        assertThatThrownBy(() -> wbs.addDependency(projectAId, new WbsDependencyCreationDto(a, otherProject, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> wbs.addDependency(projectAId, new WbsDependencyCreationDto(a, foreign, null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> wbs.getSchedule(projectBId)).isInstanceOf(ResourceNotFoundException.class);
        Long foreignLink = asTenant(orgBId, () -> {
            Long b2 = activity(projectBId, "2", null, SEP_1, SEP_10).id();
            return wbs.addDependency(projectBId, new WbsDependencyCreationDto(foreign, b2, null, null)).id();
        });
        assertThatThrownBy(() -> wbs.removeDependency(projectBId, foreignLink)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aMilestoneIsAPointInTime() {
        WbsElementCreationDto slab = WbsElementCreationDto.builder()
                .wbsCode("M1")
                .build();
        slab = slab.toBuilder()
                .title("Roof slab cast")
                .isMilestone(true)
                .endDate(SEP_10)
                .build();
        WbsElementDto milestone = wbs.createWbsElement(projectAId, slab);

        assertThat(milestone.isMilestone()).isTrue();
        assertThat(milestone.startDate()).isEqualTo(SEP_10);

        WbsElementCreationDto stretched = WbsElementCreationDto.builder()
                .wbsCode("M2")
                .title("Handover")
                .isMilestone(true)
                .startDate(SEP_1)
                .endDate(SEP_10)
                .build();
        assertThatThrownBy(() -> wbs.createWbsElement(projectAId, stretched)).isInstanceOf(InvalidRequestException.class);
    }

    // The read guard asks about the project in the path, so the element must be on that project:
    // otherwise a reader of one project reaches another's by naming its element.
    @Test
    void anElementReadThroughAnotherProjectOfTheOrganizationIsMissing() {
        WbsElementDto footings = activity(projectAId, "1", null, SEP_1, SEP_10);

        assertThat(wbs.getWbsElementById(projectAId, footings.id()).id()).isEqualTo(footings.id());
        assertThatThrownBy(() -> wbs.getWbsElementById(projectA2Id, footings.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> wbs.getWbsElementById(projectBId, footings.id()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // A write names the project in its path too, and the guard asks about that project, so the
    // element must be on it: otherwise a write addressed to one project changes another's.
    @Test
    void anElementWrittenThroughAnotherProjectOfTheOrganizationIsMissingAndUnchanged() {
        WbsElementDto footings = activity(projectAId, "1", null, SEP_1, SEP_10);
        Long id = footings.id();
        WbsElementUpdateDto rename = WbsElementUpdateDto.builder()
                .title("Renamed from elsewhere")
                .build();
        WbsMoveDto move = new WbsMoveDto(
                null,
                "9",
                null);

        for (Long wrongProject : new Long[] {projectA2Id, projectBId}) {
            assertThatThrownBy(() -> wbs.updateWbsElement(wrongProject, id, rename))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> wbs.moveWbsElement(wrongProject, id, move))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> wbs.recalculateElement(wrongProject, id))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> wbs.deleteWbsElement(wrongProject, id))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        WbsElementDto after = wbs.getWbsElementById(projectAId, id);
        assertThat(after.title()).isEqualTo(footings.title());
        assertThat(after.wbsCode()).isEqualTo("1");
        assertThat(wbs.updateWbsElement(projectAId, id, rename).title()).isEqualTo("Renamed from elsewhere");
        wbs.deleteWbsElement(projectAId, id);
        assertThatThrownBy(() -> wbs.getWbsElementById(projectAId, id)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theResponsiblePartyBelongsToTheCallersOrganizationAndIsNamedOnTheSchedule() {
        WbsElementDto footings = activity(projectAId, "1", null, SEP_1, SEP_10);

        WbsElementUpdateDto foreignEmployee = WbsElementUpdateDto.builder()
                .responsibleEmployeeId(employeeBId)
                .build();
        assertThatThrownBy(() -> wbs.updateWbsElement(projectAId, footings.id(), foreignEmployee))
                .isInstanceOf(InvalidRequestException.class);
        WbsElementUpdateDto foreignContract = WbsElementUpdateDto.builder()
                .responsibleSubContractId(subContractBId)
                .build();
        assertThatThrownBy(() -> wbs.updateWbsElement(projectAId, footings.id(), foreignContract))
                .isInstanceOf(InvalidRequestException.class);

        WbsElementUpdateDto owners = WbsElementUpdateDto.builder()
                .responsibleEmployeeId(employeeAId)
                .responsibleSubContractId(subContractAId)
                .build();
        wbs.updateWbsElement(projectAId, footings.id(), owners);

        WbsElementDto row = wbs.getSchedule(projectAId).activities().get(0);
        assertThat(row.responsibleEmployeeName()).isEqualTo("Ravi Kumar");
        assertThat(row.responsibleSubContractorName()).isEqualTo("Sree Builders");
    }

    @Test
    void anOpenActivityPastItsPlannedFinishShowsItsDelayWithoutMovingThePlan() {
        activity(projectAId, "1", null, SEP_1, SEP_10);

        WbsElementDto row = wbs.getSchedule(projectAId).activities().get(0);

        // Today at the sites is the 19th: nine days past the planned finish on the 10th.
        assertThat(row.delayDays()).isEqualTo(9);
        assertThat(row.endDate()).isEqualTo(SEP_10);

        WbsElementUpdateDto forecast = WbsElementUpdateDto.builder()
                .forecastEndDate(SEP_10.plusDays(15))
                .build();
        WbsElementDto updated = wbs.updateWbsElement(projectAId, row.id(), forecast);
        assertThat(updated.delayDays()).isEqualTo(15);
        assertThat(updated.endDate()).isEqualTo(SEP_10);
    }

    @Test
    void aPlannedFinishBeforeThePlannedStartIsRefused() {
        assertThatThrownBy(() -> activity(projectAId, "1", null, SEP_10, SEP_1)).isInstanceOf(InvalidRequestException.class);
    }
}
