package org.tornotron.echno_backend.vendor.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.tornotron.echno_backend.vendor.VendorBankAccount;
import org.tornotron.echno_backend.vendor.dto.VendorBankAccountDto;

/** Maps {@link VendorBankAccount} to its DTO. All fields by name. */
@Mapper(componentModel = "spring")
public interface VendorBankAccountMapper {
    @Mapping(target = "isDefault", source = "default")
    VendorBankAccountDto toDto(VendorBankAccount account);
}
