package org.tornotron.echno_backend.vendor;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.vendor.dto.VendorSummaryDto;

import java.math.BigDecimal;

@Service
public class VendorSummaryService {

    @PersistenceContext
    private EntityManager entityManager;

    private final VendorRepository vendorRepository;

    public VendorSummaryService(VendorRepository vendorRepository) {
        this.vendorRepository = vendorRepository;
    }

    @Transactional(readOnly = true)
    public VendorSummaryDto getVendorSummary(Long vendorId) {
        Vendor vendor = vendorRepository.findByIdAndOrganization_Id(vendorId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException("Vendor with ID " + vendorId + " was not found in this organization"));

        // Purchase Order aggregates
        Object[] poResult = (Object[]) entityManager
                .createQuery("SELECT COUNT(po), COALESCE(SUM(po.totalAmount), 0) " +
                        "FROM PurchaseOrder po WHERE po.vendor.id = :vendorId")
                .setParameter("vendorId", vendorId)
                .getSingleResult();

        // Payable aggregates
        Object[] payResult = (Object[]) entityManager
                .createQuery("SELECT COALESCE(SUM(p.amountRecorded), 0), " +
                        "COALESCE(SUM(p.amountPaid), 0), " +
                        "COALESCE(SUM(p.amountRecorded - p.amountPaid), 0) " +
                        "FROM Payable p WHERE p.vendor.id = :vendorId")
                .setParameter("vendorId", vendorId)
                .getSingleResult();

        // GRN aggregates
        Object[] grnResult = (Object[]) entityManager
                .createQuery("SELECT COUNT(grn), COALESCE(SUM(grn.invoiceAmount), 0) " +
                        "FROM GoodsReceivedNote grn WHERE grn.vendor.id = :vendorId")
                .setParameter("vendorId", vendorId)
                .getSingleResult();

        return new VendorSummaryDto(
                vendorId,
                vendor.getVendorName(),
                (Long) poResult[0],
                (BigDecimal) poResult[1],
                (BigDecimal) payResult[0],
                (BigDecimal) payResult[1],
                (BigDecimal) payResult[2],
                (Long) grnResult[0],
                // invoiceAmount is Double in entity, convert to BigDecimal
                BigDecimal.valueOf(((Number) grnResult[1]).doubleValue()));
    }
}
