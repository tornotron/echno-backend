package org.tornotron.echno_backend.modules.workprogress.billing.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.common.configuration.ThymeleafConfig;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.BillingModel;
import org.tornotron.echno_backend.modules.workprogress.billing.dto.BillDto;
import org.tornotron.echno_backend.pdfGeneration.PdfRenderer;
import org.tornotron.echno_backend.pdfGeneration.ReportText;

/** Rupees on the printed bill are grouped the Indian way, and its times are the sites' wall time. */
class ContractBillPdfServiceTest {

    private static final ZoneId KOLKATA = ZoneId.of("Asia/Kolkata");

    @Test
    void rupeesUseIndianGrouping() {
        assertThat(ContractBillPdfService.inr(new BigDecimal("4250000"))).isEqualTo("Rs. 42,50,000.00");
        assertThat(ContractBillPdfService.inr(new BigDecimal("2199933.735"))).isEqualTo("Rs. 21,99,933.74");
        assertThat(ContractBillPdfService.inr(new BigDecimal("999.5"))).isEqualTo("Rs. 999.50");
        assertThat(ContractBillPdfService.inr(new BigDecimal("1000"))).isEqualTo("Rs. 1,000.00");
        assertThat(ContractBillPdfService.inr(new BigDecimal("123456789012"))).isEqualTo("Rs. 1,23,45,67,89,012.00");
        assertThat(ContractBillPdfService.inr(new BigDecimal("-150000"))).isEqualTo("Rs. -1,50,000.00");
    }

    @Test
    void aUtcStampPrintsAsSiteTimeAcrossMidnight() {
        assertThat(ContractBillPdfService.siteStamp(LocalDateTime.of(2026, 9, 18, 20, 0), KOLKATA))
                .isEqualTo("19 Sep 2026, 01:30");
        assertThat(ContractBillPdfService.siteStamp(null, KOLKATA)).isEqualTo(ReportText.DASH);
    }

    @Test
    void everySigningTimeAndTheFooterPrintInTheSitesZone() throws Exception {
        ContractBillPdfService service = new ContractBillPdfService(new ThymeleafConfig().pdfTemplateEngine(),
                new PdfRenderer(), Clock.fixed(Instant.parse("2026-09-18T20:00:00Z"), KOLKATA));

        String text = text(service.render(bill(
                LocalDateTime.of(2026, 9, 18, 4, 0),     // prepared, 09:30 at the site
                LocalDateTime.of(2026, 9, 18, 5, 0),     // submitted, 10:30
                LocalDateTime.of(2026, 9, 18, 6, 15),    // verified, 11:45
                LocalDateTime.of(2026, 9, 18, 7, 0),     // certified, 12:30
                LocalDateTime.of(2026, 9, 18, 19, 0)))); // approved, 00:30 the next day

        assertThat(text).contains("18 Sep 2026, 09:30", "18 Sep 2026, 10:30", "18 Sep 2026, 11:45",
                "18 Sep 2026, 12:30", "19 Sep 2026, 00:30");
        // The footer, generated at the clock's 20:00 UTC; the text stripper moves its full stop about.
        assertThat(text).contains("Generated").contains("19 Sep 2026, 01:30");
        assertThat(text).doesNotContain("18 Sep 2026, 04:00", "18 Sep 2026, 19:00");
    }

    private static String text(byte[] pdf) throws Exception {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
        }
    }

    private static BillDto bill(LocalDateTime created, LocalDateTime submitted, LocalDateTime verified,
                                LocalDateTime certified, LocalDateTime approved) {
        BigDecimal ten = BigDecimal.TEN;
        return new BillDto(UUID.randomUUID(), 1L, "Tower B", 1L, "CP-1", "Civil works", "ABC Constructions",
                ten, BillingModel.RUNNING_ACCOUNT, "RA-01", null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, List.of(), List.of(), List.of(),
                ten, ten, ten, ten, ten, ten, ten, true, "Asha", "Asha", submitted, "Ravi", verified,
                "Meera", certified, "Anil", approved, false, null, created, created, null, null, null);
    }
}
