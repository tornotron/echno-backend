package org.tornotron.echno_backend.finance.report.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.finance.report.dtos.BalanceSheetReport;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport;
import org.tornotron.echno_backend.finance.report.dtos.ProfitAndLossReport;
import org.tornotron.echno_backend.finance.report.dtos.TrialBalanceReport;
import org.tornotron.echno_backend.finance.report.service.DocumentsIssuedReportService;
import org.tornotron.echno_backend.finance.report.service.ReportService;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/finance/reports/web")
@RequiredArgsConstructor
@Tag(
        name = "Finance Reports",
        description = "Standard accounting reports computed from the ledger: trial balance, profit and "
                + "loss, and balance sheet, and the GST documents-issued summary. Each ledger report is computed on demand from posted journal entries "
                + "for the requested date or date range. All endpoints are tenant scoped and need finance "
                + "read."
)
public class ReportControllerWeb {

    private final ReportService service;
    private final DocumentsIssuedReportService documentsIssuedService;

    @GetMapping("/trial-balance")
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "Get the trial balance",
            description = "Returns the trial balance as of the given date: every account with its debit "
                    + "and credit totals, and whether the ledger balances."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Trial balance computed and returned"),
            @ApiResponse(responseCode = "400", description = "asOfDate is missing or not a valid ISO date"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records")
    })
    public TrialBalanceReport trialBalance(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)LocalDate asOfDate
            ) {
        return service.trailBalanceReport(asOfDate);
    }

    @GetMapping("/profit-and-loss")
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "Get the profit and loss statement",
            description = "Returns income and expense account totals between fromDate and toDate, and the "
                    + "resulting net profit."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Profit and loss statement computed and returned"),
            @ApiResponse(responseCode = "400", description = "fromDate or toDate is missing, not a valid ISO date, or fromDate is after toDate"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records")
    })
    public ProfitAndLossReport profitAndLoss(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return service.profitAndLoss(fromDate, toDate);
    }

    @GetMapping("/balance-sheet")
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "Get the balance sheet",
            description = "Returns assets, liabilities and equity as of the given date, with their totals "
                    + "and whether the balance sheet balances."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Balance sheet computed and returned"),
            @ApiResponse(responseCode = "400", description = "asOfDate is missing or not a valid ISO date"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records")
    })
    public BalanceSheetReport balanceSheet(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOfDate) {
        return service.balanceSheet(asOfDate);
    }

    @GetMapping("/documents-issued")
    @PreAuthorize("@access.can('finance', 'read')")
    @Operation(
            summary = "Get the GST documents-issued summary",
            description = "Returns, for GSTR-1 Table 13, the organization's outward invoice series with a "
                    + "document dated between fromDate and toDate (inclusive, on the invoice date or the "
                    + "construction invoice issue date): customer invoices (SCH/0123/2027) and construction "
                    + "sales and service invoices (SCH/C0123/2027). Each row gives the first and last number, "
                    + "the count, how many are cancelled and how many are still drafts, and the net issued. "
                    + "Each number shape has its own row: the current shape per organization prefix, and the "
                    + "earlier INV-2026-000012 and CINV-2026-000004 numbers per year label, since their "
                    + "counters restarted each year. Purchase and expense bills are not outward documents and "
                    + "are left out. The AR invoice raised when a sales or service construction invoice is "
                    + "approved is only that invoice's receivable record: it is left out of every count and "
                    + "reported as excludedLinkedCount. Such records are now numbered SCH-AR-0001/2027 and get "
                    + "a row of their own with nothing counted; ranges from before that change may show gaps in "
                    + "the customer invoice series where records took numbers from it."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Summary computed and returned; rows is empty when "
                    + "nothing was numbered in the range"),
            @ApiResponse(responseCode = "400", description = "fromDate or toDate is missing, not a valid ISO date, "
                    + "or toDate is before fromDate; or no organization is in context"),
            @ApiResponse(responseCode = "403", description = "Caller may not read finance records")
    })
    public DocumentsIssuedReport documentsIssued(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return documentsIssuedService.documentsIssued(fromDate, toDate);
    }
}
