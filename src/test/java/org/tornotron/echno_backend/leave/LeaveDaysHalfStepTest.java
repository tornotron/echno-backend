package org.tornotron.echno_backend.leave;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LeaveDaysHalfStepTest {

    @Test
    void wholeAndHalfDaysAreAccepted() {
        assertThatCode(() -> {
            LeaveDays.requireHalfDayStep(null, "days");
            LeaveDays.requireHalfDayStep(0.0, "days");
            LeaveDays.requireHalfDayStep(12.0, "days");
            LeaveDays.requireHalfDayStep(1.5, "days");
            LeaveDays.requireHalfDayStep(-0.5, "days");
        }).doesNotThrowAnyException();
    }

    @Test
    void anyOtherFractionIsRefused() {
        assertThatThrownBy(() -> LeaveDays.requireHalfDayStep(1.37, "days"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("half a day");
        assertThatThrownBy(() -> LeaveDays.requireHalfDayStep(-0.25, "days"))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void bookableFiguresAreRoundedDown() {
        assertThat(LeaveDays.floorToHalf(1.37)).isEqualTo(1.0);
        assertThat(LeaveDays.floorToHalf(1.99)).isEqualTo(1.5);
        assertThat(LeaveDays.floorToHalf(2.4999999999999996)).isEqualTo(2.5);
        assertThat(LeaveDays.floorToHalf(-0.3)).isEqualTo(-0.5);
    }
}
