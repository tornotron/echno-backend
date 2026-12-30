package org.tornotron.echno_backend.invitation;

import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.invitation.InvitationSheet.Line;
import org.tornotron.echno_backend.invitation.InvitationSheet.Result;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Reading a list of people from .xlsx and .csv, and the guards on what is read. */
class InvitationSheetTest {

    static byte[] xlsx(Object[]... rows) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Workbook workbook = new Workbook(out, "test", "1.0");
            Worksheet sheet = workbook.newWorksheet("Employees");
            for (int r = 0; r < rows.length; r++) {
                for (int c = 0; c < rows[r].length; c++) {
                    Object value = rows[r][c];
                    if (value instanceof Number n) {
                        sheet.value(r, c, n);
                    } else if (value != null) {
                        sheet.value(r, c, value.toString());
                    }
                }
            }
            workbook.finish();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theTemplateReadsBackAsAHeaderWithNobodyUnderIt() {
        Result result = InvitationSheet.read(InvitationSheet.template(), "employee-invitations.xlsx");

        assertThat(result.sheetName()).isEqualTo("Employees");
        assertThat(result.lines()).isEmpty();
        assertThat(result.fileErrors()).singleElement().asString().contains("nobody listed");
    }

    @Test
    void columnsAreFoundByNameInAnyOrderUnderATitle() {
        Result result = InvitationSheet.read(xlsx(
                new Object[]{"Site crew, January"},
                new Object[]{},
                new Object[]{"Mobile", "Email Address", "Full Name", "Job title"},
                new Object[]{9847012345L, " Ravi.Kumar@Example.com ", "Ravi Kumar", "Site Engineer"},
                new Object[]{},
                new Object[]{null, "asha@example.com", "Asha", null}), "crew.xlsx");

        assertThat(result.fileErrors()).isEmpty();
        assertThat(result.lines()).containsExactly(
                new Line(4, "Ravi Kumar", "Ravi.Kumar@Example.com", "Site Engineer", "9847012345"),
                new Line(6, "Asha", "asha@example.com", null, null));
    }

    @Test
    void aSheetWithoutNameAndEmailColumnsIsRefused() {
        Result result = InvitationSheet.read(xlsx(new Object[]{"Person", "Contact"}, new Object[]{"A", "B"}), "x.xlsx");

        assertThat(result.lines()).isEmpty();
        assertThat(result.fileErrors()).singleElement().asString().contains("\"Name\" and an \"Email\"");
    }

    @Test
    void fiveHundredPeopleAreReadAndFiveHundredAndOneAreRefusedWhole() {
        Object[][] rows = new Object[InvitationSheet.MAX_ROWS + 2][];
        rows[0] = new Object[]{"Name", "Email"};
        for (int i = 1; i < rows.length; i++) {
            rows[i] = new Object[]{"Person " + i, "p" + i + "@example.com"};
        }
        Object[][] fiveHundred = java.util.Arrays.copyOf(rows, InvitationSheet.MAX_ROWS + 1);

        assertThat(InvitationSheet.read(xlsx(fiveHundred), "x.xlsx").lines()).hasSize(InvitationSheet.MAX_ROWS);
        Result over = InvitationSheet.read(xlsx(rows), "x.xlsx");
        assertThat(over.lines()).isEmpty();
        assertThat(over.fileErrors()).singleElement().asString().contains("more than 500 people");
    }

    @Test
    void aCsvIsReadWithQuotesASemicolonSeparatorAndAByteOrderMark() {
        String csv = "\uFEFFName,Email,Designation,Phone\r\n"
                + "\"Kumar, Ravi\",ravi@example.com,\"Site \"\"Lead\"\" Engineer\",+91 98470 12345\r\n"
                + ",,,\r\n"
                + "Asha,asha@example.com,,\n";
        Result comma = InvitationSheet.read(csv.getBytes(StandardCharsets.UTF_8), "people.csv");

        assertThat(comma.fileErrors()).isEmpty();
        assertThat(comma.lines()).containsExactly(
                new Line(2, "Kumar, Ravi", "ravi@example.com", "Site \"Lead\" Engineer", "+91 98470 12345"),
                new Line(4, "Asha", "asha@example.com", null, null));

        Result semicolon = InvitationSheet.read("Name;Email\nAsha;asha@example.com\n".getBytes(StandardCharsets.UTF_8),
                "people.csv");
        assertThat(semicolon.lines()).containsExactly(new Line(2, "Asha", "asha@example.com", null, null));
    }

    @Test
    void aCsvSavedAsWindowsTextKeepsItsAccents() {
        byte[] bytes = "Name,Email\nJosé,jose@example.com\n".getBytes(java.nio.charset.Charset.forName("windows-1252"));

        assertThat(InvitationSheet.read(bytes, "people.csv").lines())
                .containsExactly(new Line(2, "José", "jose@example.com", null, null));
    }

    @Test
    void aFileOverTwoMegabytesIsRefusedUnread() {
        byte[] big = new byte[(int) InvitationSheet.MAX_FILE_BYTES + 1];

        assertThat(InvitationSheet.read(big, "big.xlsx").fileErrors()).singleElement().asString().contains("2 MB");
    }

    @Test
    void aWorkbookThatUnpacksPastTheCapIsRefusedBeforeItIsRead() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            byte[] zeros = new byte[1024 * 1024];
            for (int i = 0; i <= InvitationSheet.MAX_UNPACKED_BYTES / zeros.length; i++) {
                zip.write(zeros);
            }
            zip.closeEntry();
        }
        byte[] bomb = out.toByteArray();
        assertThat(bomb.length).isLessThan((int) InvitationSheet.MAX_FILE_BYTES);

        Result result = InvitationSheet.read(bomb, "bomb.xlsx");

        assertThat(result.lines()).isEmpty();
        assertThat(result.fileErrors()).singleElement().asString().contains("unpacks to more than");
    }

    @Test
    void aWorkbookWithTooManyPartsIsRefused() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i <= InvitationSheet.MAX_ENTRIES; i++) {
                zip.putNextEntry(new ZipEntry("part" + i + ".xml"));
                zip.closeEntry();
            }
        }

        assertThat(InvitationSheet.read(out.toByteArray(), "many.xlsx").fileErrors())
                .singleElement().asString().contains("more parts");
    }

    @Test
    void aBinaryThatIsNeitherIsRefused() {
        byte[] pdf = {'%', 'P', 'D', 'F', 0, 1, 2, 3};

        assertThat(InvitationSheet.read(pdf, "list.pdf").fileErrors())
                .singleElement().asString().contains("not an Excel workbook");
    }

    @Test
    void aSheetOfManyBlankRowsStopsAtTheScanCap() {
        StringBuilder csv = new StringBuilder("Name,Email\n");
        csv.append(",\n".repeat(InvitationSheet.MAX_SCANNED_ROWS + 1));
        csv.append("Asha,asha@example.com\n");

        Result result = InvitationSheet.read(csv.toString().getBytes(StandardCharsets.UTF_8), "x.csv");

        assertThat(result.lines()).isEmpty();
        assertThat(result.fileErrors()).singleElement().asString().contains("more than 10000 rows");
    }
}
