package org.tornotron.echno_backend.enquiry;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.tornotron.echno_backend.common.exception.TooManyAttemptsException;
import org.tornotron.echno_backend.common.mail.LogMailSender;
import org.tornotron.echno_backend.common.mail.MailSender;
import org.tornotron.echno_backend.common.ratelimit.AttemptBuckets;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EnquiryServiceTest {

    private static final EnquiryRequest DEMO = new EnquiryRequest(EnquiryType.DEMO, "Visitor",
            "visitor@example.com", "Example", null, "1-10", null, "");

    private final PublicEnquiryRepository repository = mock(PublicEnquiryRepository.class);

    @SuppressWarnings("unchecked")
    private final ObjectProvider<MailSender> mail = mock(ObjectProvider.class);

    private EnquiryService service(AttemptBuckets buckets) {
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        return new EnquiryService(repository, mail, buckets, "enquiries@example.test", 1, 60);
    }

    @Test
    void anUnreachableSharedLimitStillLimits() {
        AttemptBuckets unreachable = (key, configuration) -> {
            throw new IllegalStateException("redis is down");
        };
        EnquiryService service = service(unreachable);

        service.submit(DEMO, "203.0.113.1");

        assertThatThrownBy(() -> service.submit(DEMO, "203.0.113.1"))
                .isInstanceOf(TooManyAttemptsException.class);
    }

    @Test
    void theLogSenderDoesNotMarkAnEnquiryDelivered() {
        when(mail.getIfAvailable()).thenReturn(new LogMailSender());
        AttemptBuckets unreachable = (key, configuration) -> {
            throw new IllegalStateException("redis is down");
        };

        service(unreachable).submit(DEMO, "203.0.113.2");

        verify(repository, times(1)).save(any());
    }
}
