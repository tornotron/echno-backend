package org.tornotron.echno_backend.enquiry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.tornotron.echno_backend.common.mail.MailMessage;
import org.tornotron.echno_backend.common.mail.MailSendException;
import org.tornotron.echno_backend.common.mail.MailSender;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The website forms through the real security chain: no token, one email, limits and refusals. */
@ActiveProfiles("local")
@SpringBootTest(properties = {
        "keycloak-initializer.initialize-on-startup=false",
        "echno.cache.provider=caffeine",
        "echno.mail.provider=log",
        "echno.mail.from=no-reply@example.test",
        "echno.enquiries.recipient=enquiries@example.test",
        "echno.enquiries.per-client-hourly=2"
})
@AutoConfigureMockMvc
class PublicEnquiryIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PublicEnquiryRepository enquiries;

    @MockitoBean
    private MailSender mail;

    @BeforeEach
    void empty() {
        enquiries.deleteAll();
        reset(mail);
        when(mail.send(any())).thenReturn("id");
    }

    private ResultActions submit(String client, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/public/enquiries").header("CF-Connecting-IP", client)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String contact(String email, String message, String website) {
        return """
                {"type": "contact", "name": "Site\\nVisitor", "email": "%s", "company": "Example",
                 "subject": "general", "message": "%s", "website": "%s"}
                """.formatted(email, message, website);
    }

    @Test
    void aValidSubmissionIsStoredAndSendsOneEmailToTheRecipient() throws Exception {
        submit("203.0.113.1", contact("visitor@example.com", "Hello <b>", "")).andExpect(status().isAccepted());

        ArgumentCaptor<MailMessage> sent = ArgumentCaptor.forClass(MailMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().to()).isEqualTo("enquiries@example.test");
        assertThat(sent.getValue().replyTo()).isEqualTo("visitor@example.com");
        assertThat(sent.getValue().text()).contains("Name: Site Visitor", "Hello <b>");
        assertThat(sent.getValue().html()).contains("Hello &lt;b&gt;").doesNotContain("<b>");
        assertThat(enquiries.findAll()).singleElement()
                .satisfies(stored -> assertThat(stored.getDeliveredAt()).isNotNull());
    }

    @Test
    void aFailedSendKeepsTheSubmission() throws Exception {
        when(mail.send(any())).thenThrow(new MailSendException("refused", true, new IllegalStateException()));

        submit("203.0.113.2", contact("visitor@example.com", "Hello", "")).andExpect(status().isAccepted());

        assertThat(enquiries.findAll()).singleElement()
                .satisfies(stored -> assertThat(stored.getDeliveredAt()).isNull());
    }

    @Test
    void aFilledHoneypotIsAcceptedAndDiscarded() throws Exception {
        submit("203.0.113.3", contact("visitor@example.com", "Hello", "http://spam.example"))
                .andExpect(status().isAccepted());

        verifyNoInteractions(mail);
        assertThat(enquiries.count()).isZero();
    }

    @Test
    void oneClientIsLimited() throws Exception {
        String body = contact("visitor@example.com", "Hello", "");
        submit("203.0.113.4", body).andExpect(status().isAccepted());
        submit("203.0.113.4", body).andExpect(status().isAccepted());
        submit("203.0.113.4", body).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        submit("203.0.113.5", body).andExpect(status().isAccepted());
    }

    @Test
    void badInputIsRefused() throws Exception {
        submit("203.0.113.6", contact("not-an-address", "Hello", "")).andExpect(status().isBadRequest());
        submit("203.0.113.6", contact("visitor@example.com", "", "")).andExpect(status().isBadRequest());
        submit("203.0.113.6", contact("visitor@example.com", "x".repeat(5001), ""))
                .andExpect(status().isBadRequest());
        submit("203.0.113.6", """
                {"type": "demo", "name": "Visitor", "email": "visitor@example.com"}
                """).andExpect(status().isBadRequest());
        submit("203.0.113.6", contact("visitor@example.com", "x".repeat(20_000), ""))
                .andExpect(status().isPayloadTooLarge());

        verifyNoInteractions(mail);
        assertThat(enquiries.count()).isZero();
    }
}
