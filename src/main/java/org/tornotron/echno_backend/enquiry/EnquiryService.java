package org.tornotron.echno_backend.enquiry;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import org.tornotron.echno_backend.common.exception.TooManyAttemptsException;
import org.tornotron.echno_backend.common.mail.MailMessage;
import org.tornotron.echno_backend.common.mail.MailSender;
import org.tornotron.echno_backend.common.ratelimit.AttemptBuckets;

import java.time.Duration;
import java.time.Instant;

/**
 * Takes a public form submission: limits it, stores it, and emails it to
 * {@code echno.enquiries.recipient}.
 *
 * <p>Stored first, so that accepting a submission never means losing it: a stack with no mail sender,
 * or a send that fails, leaves a row with no {@code delivered_at} and a warning in the log.
 */
@Service
@Slf4j
public class EnquiryService {

    private final PublicEnquiryRepository repository;
    private final ObjectProvider<MailSender> mail;
    private final AttemptBuckets buckets;
    private final String recipient;
    private final BucketConfiguration perClient;
    private final BucketConfiguration overall;

    public EnquiryService(PublicEnquiryRepository repository, ObjectProvider<MailSender> mail,
                          AttemptBuckets buckets,
                          @Value("${echno.enquiries.recipient:management@fereydon.com}") String recipient,
                          @Value("${echno.enquiries.per-client-hourly:5}") int perClientHourly,
                          @Value("${echno.enquiries.overall-hourly:60}") int overallHourly) {
        this.repository = repository;
        this.mail = mail;
        this.buckets = buckets;
        this.recipient = recipient.trim();
        this.perClient = hourly(perClientHourly);
        this.overall = hourly(overallHourly);
    }

    private static BucketConfiguration hourly(int allowance) {
        return BucketConfiguration.builder()
                .addLimit(Bandwidth.builder().capacity(allowance)
                        .refillGreedy(allowance, Duration.ofHours(1)).build())
                .build();
    }

    public void submit(EnquiryRequest request, String clientAddress) {
        if (request.website() != null && !request.website().isBlank()) {
            log.info("Public enquiry discarded: the honeypot field was filled");
            return;
        }
        spend("enquiry:client:" + clientAddress, perClient);
        // The client address is only as good as the header it came from, so one ceiling for
        // everyone bounds the mail a caller who varies it can cause.
        spend("enquiry:all", overall);

        PublicEnquiry enquiry = new PublicEnquiry();
        enquiry.setType(request.type());
        enquiry.setName(oneLine(request.name()));
        enquiry.setEmail(request.email().trim());
        enquiry.setCompany(oneLine(request.company()));
        enquiry.setSubject(oneLine(request.subject()));
        enquiry.setTeamSize(oneLine(request.teamSize()));
        enquiry.setMessage(request.message() == null ? null : request.message().strip());
        enquiry.setCreatedAt(Instant.now());
        send(repository.save(enquiry));
    }

    private void send(PublicEnquiry enquiry) {
        MailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.warn("Public enquiry {} is stored but NOT emailed: this stack has no mail sender "
                    + "(echno.mail.provider)", enquiry.getId());
            return;
        }
        try {
            String reference = sender.send(message(enquiry));
            log.info("Public enquiry {} handed to the mail sender for {}: {}", enquiry.getId(), recipient,
                    reference);
        } catch (RuntimeException e) {
            log.warn("Public enquiry {} is stored but NOT emailed: {}", enquiry.getId(), e.getMessage());
            return;
        }
        enquiry.setDeliveredAt(Instant.now());
        repository.save(enquiry);
    }

    private MailMessage message(PublicEnquiry enquiry) {
        String kind = enquiry.getType() == EnquiryType.DEMO ? "demo request" : "contact enquiry";
        StringBuilder text = new StringBuilder("A ").append(kind).append(" from the website (reference ")
                .append(enquiry.getId()).append(").\n\n");
        line(text, "Name", enquiry.getName());
        line(text, "Email", enquiry.getEmail());
        line(text, "Company", enquiry.getCompany());
        line(text, "Subject", enquiry.getSubject());
        line(text, "Team size", enquiry.getTeamSize());
        if (enquiry.getMessage() != null && !enquiry.getMessage().isBlank()) {
            text.append("\nMessage:\n").append(enquiry.getMessage()).append('\n');
        }
        String body = text.toString();
        return new MailMessage(recipient, "Echno website: " + kind,
                "<pre style=\"white-space: pre-wrap; font-family: sans-serif\">"
                        + HtmlUtils.htmlEscape(body, "UTF-8") + "</pre>",
                body, enquiry.getEmail());
    }

    private static void line(StringBuilder text, String label, String value) {
        if (value != null && !value.isBlank()) {
            text.append(label).append(": ").append(value).append('\n');
        }
    }

    private static String oneLine(String value) {
        return value == null ? null : value.replaceAll("\\p{Cntrl}+", " ").strip();
    }

    /** Redis being unreachable leaves the limit unavailable, which lets the request through. */
    private void spend(String key, BucketConfiguration configuration) {
        ConsumptionProbe probe;
        try {
            probe = buckets.bucketFor(key, configuration).tryConsumeAndReturnRemaining(1);
        } catch (RuntimeException e) {
            log.warn("Enquiry rate limit unavailable: {}", e.getMessage());
            return;
        }
        if (!probe.isConsumed()) {
            throw new TooManyAttemptsException("Too many enquiries. Please try again later.",
                    Duration.ofNanos(probe.getNanosToWaitForRefill()));
        }
    }
}
