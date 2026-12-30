package org.tornotron.echno_backend.finance.paymentreversal.mapper;

import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.tornotron.echno_backend.finance.paymentreversal.domain.PaymentReversal;
import org.tornotron.echno_backend.finance.paymentreversal.dtos.PaymentReversalDto;
import org.tornotron.echno_backend.user.UserNameLookup;

import java.util.Map;
import java.util.UUID;

/**
 * Maps a payment reversal to its DTO. The names come from the {@link UserNameLookup} the caller
 * hands in, as {@code DocumentReversalMapper} takes them, so the mapper touches no repository. The
 * bill ids come the same way: by payment id, read by the caller for the whole page at once.
 */
@Mapper(componentModel = "spring")
public interface PaymentReversalMapper {

    @Mapping(source = "organization.id", target = "organizationId")
    @Mapping(target = "needsSecondApproval", expression = "java(reversal.getBillCount() > 1)")
    @Mapping(target = "requestedByName", expression = "java(names.nameOf(reversal.getRequestedBy()))")
    @Mapping(target = "firstApprovedByName", expression = "java(names.nameOf(reversal.getFirstApprovedBy()))")
    @Mapping(target = "decidedByName", expression = "java(names.nameOf(reversal.getDecidedBy()))")
    @Mapping(target = "billId", expression = "java(billIds.get(reversal.getPaymentId()))")
    PaymentReversalDto toDto(PaymentReversal reversal, @Context UserNameLookup names,
                             @Context Map<UUID, UUID> billIds);
}
