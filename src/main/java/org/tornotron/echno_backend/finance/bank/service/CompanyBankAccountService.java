package org.tornotron.echno_backend.finance.bank.service;

import org.springframework.data.domain.Sort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.AccountNotFoundException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.finance.bank.domain.CompanyBankAccount;
import org.tornotron.echno_backend.finance.bank.dtos.CompanyBankAccountDto;
import org.tornotron.echno_backend.finance.bank.dtos.CreateCompanyBankAccountRequest;
import org.tornotron.echno_backend.finance.bank.mapper.CompanyBankAccountMapper;
import org.tornotron.echno_backend.finance.bank.repositories.CompanyBankAccountRepository;
import org.tornotron.echno_backend.finance.ledger.domain.Account;
import org.tornotron.echno_backend.finance.ledger.repositories.AccountRepository;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CompanyBankAccountService {

    private final CompanyBankAccountRepository repository;
    private final AccountRepository accountRepository;
    private final CompanyBankAccountMapper mapper;
    private final TenantEntityHelper tenantEntityHelper;

    /**
     * Returns every bank account the tenant has registered, active and closed.
     *
     * <p>Deliberately unpaginated. The set is bounded by how many accounts a company operates,
     * which is a decision it makes, not by how long it has operated or how much it has moved
     * through them. Payments and receipts against these accounts are separate tables and are
     * paged.
     *
     * @return Every company bank account in the current tenant.
     */
    @Transactional(readOnly = true)
    public List<CompanyBankAccountDto> findAll() {
        return mapper.toDtos(repository.findAll(Sort.by("bankName", "id")));
    }

    @Transactional(readOnly = true)
    public List<CompanyBankAccountDto> findAllActive() {
        return mapper.toDtos(repository.findByActiveTrueOrderByBankNameAscIdAsc());
    }

    @Transactional(readOnly = true)
    public CompanyBankAccountDto findById(UUID id) {
        return repository.findScopedById(id)
                .map(mapper::toDto)
                .orElseThrow(() -> new ResourceNotFoundException("Company Bank Account not found: " + id));
    }

    @Transactional
    public CompanyBankAccountDto create(CreateCompanyBankAccountRequest req) {
        Account ledgerAccount = accountRepository.findScopedById(req.ledgerAccountId())
                .orElseThrow(() -> new AccountNotFoundException(req.ledgerAccountId()));

        CompanyBankAccount account = new CompanyBankAccount();
        account.setBankName(req.bankName());
        account.setAccountNumber(req.accountNumber());
        account.setAccountHolderName(req.accountHolderName());
        account.setIfscCode(req.ifscCode());
        account.setSwiftCode(req.swiftCode());
        account.setDefault(req.isDefault());
        account.setLedgerAccount(ledgerAccount);
        account.setOrganization(tenantEntityHelper.resolveCurrentOrganization());

        return mapper.toDto(repository.save(account));
    }

    @Transactional
    public CompanyBankAccountDto deactivate(UUID id) {
        CompanyBankAccount account = repository.findScopedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Company Bank Account not found: " + id));
        account.setActive(false);
        return mapper.toDto(account);
    }
}
