package org.tornotron.echno_backend.leave.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.tornotron.echno_backend.leave.EarnedLeaveAccrual;
import org.tornotron.echno_backend.leave.LeaveEncashment;
import org.tornotron.echno_backend.leave.dto.EarnedLeaveAccrualDto;
import org.tornotron.echno_backend.leave.dto.LeaveEncashmentDto;

/** Maps Earned Leave accrual entries and encashment requests to their DTOs. */
@Mapper(componentModel = "spring")
public interface EarnedLeaveMapper {

    @Mapping(source = "employee.id", target = "employeeId")
    @Mapping(source = "leavePolicy.id", target = "leavePolicyId")
    EarnedLeaveAccrualDto toAccrualDto(EarnedLeaveAccrual accrual);

    @Mapping(source = "employee.id", target = "employeeId")
    @Mapping(source = "employee.employeeName", target = "employeeName")
    @Mapping(source = "leavePolicy.id", target = "leavePolicyId")
    @Mapping(source = "leavePolicy.leaveTypeName", target = "leavePolicyName")
    @Mapping(source = "leaveTransaction.id", target = "leaveTransactionId")
    LeaveEncashmentDto toEncashmentDto(LeaveEncashment encashment);
}
