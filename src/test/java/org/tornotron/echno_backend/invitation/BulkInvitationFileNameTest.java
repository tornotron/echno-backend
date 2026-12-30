package org.tornotron.echno_backend.invitation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The file name the import history keeps. */
class BulkInvitationFileNameTest {

    @Test
    void keepsAPlainName() {
        assertThat(BulkInvitationService.fileName("site team.xlsx")).isEqualTo("site team.xlsx");
    }

    @Test
    void dropsAnyFolderPart() {
        assertThat(BulkInvitationService.fileName("C:\\Users\\hr\\people.csv")).isEqualTo("people.csv");
        assertThat(BulkInvitationService.fileName("/home/hr/people.csv")).isEqualTo("people.csv");
        assertThat(BulkInvitationService.fileName("../../people.csv")).isEqualTo("people.csv");
    }

    @Test
    void dropsControlAndDirectionCharacters() {
        assertThat(BulkInvitationService.fileName("people\r\n.csv")).isEqualTo("people.csv");
        assertThat(BulkInvitationService.fileName("invoice\u202Excsl.exe")).isEqualTo("invoicexcsl.exe");
    }

    @Test
    void blankIsAbsent() {
        assertThat(BulkInvitationService.fileName(null)).isNull();
        assertThat(BulkInvitationService.fileName("   ")).isNull();
        assertThat(BulkInvitationService.fileName("C:\\folder\\")).isNull();
    }

    @Test
    void neverLongerThanTheColumn() {
        assertThat(BulkInvitationService.fileName("a".repeat(300))).hasSize(BulkInvitationService.MAX_FILE_NAME);
    }
}
