package org.tornotron.echno_backend.subcontract.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.subcontract.ContractMilestone;
import org.tornotron.echno_backend.subcontract.SubContract;
import org.tornotron.echno_backend.subcontract.dto.ContractMilestoneDto;
import org.tornotron.echno_backend.subcontract.dto.SubContractDto;
import org.tornotron.echno_backend.subcontract.enums.SubContractPaymentStatus;

import java.time.Clock;
import java.time.LocalDate;

/**
 * Maps {@link SubContract} and its milestones to their DTOs. Organization flattens
 * to id; the milestone collection maps element-wise via {@link #toMilestoneDto}.
 */
@Mapper(componentModel = "spring")
public abstract class SubContractMapper {

    /** "Today" is a site date, so a milestone's lateness is judged in the sites' zone (#1109). */
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    // Optional so a test context that imports this class alone keeps the default site zone.
    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    @Mapping(source = "organization.id", target = "organizationId")
    @Mapping(target = "paymentStatus", expression = "java(paymentStatusOf(subContract))")
    public abstract SubContractDto toDto(SubContract subContract);

    /** The derived payment status the list badge shows (#863). */
    public String paymentStatusOf(SubContract subContract) {
        return SubContractPaymentStatus.derive(
                subContract.getContractValue(),
                subContract.getTotalPaid(),
                subContract.getEndDate(),
                LocalDate.now(siteClock)).value();
    }

    public abstract ContractMilestoneDto toMilestoneDto(ContractMilestone milestone);
}
