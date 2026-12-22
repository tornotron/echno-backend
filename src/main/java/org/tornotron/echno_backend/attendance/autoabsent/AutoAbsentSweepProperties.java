package org.tornotron.echno_backend.attendance.autoabsent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * How the auto-absent sweep behaves. Bound from the {@code echno.attendance.auto-absent.*} block in
 * application.yml.
 */
@Data
@Component
@ConfigurationProperties(prefix = "echno.attendance.auto-absent")
public class AutoAbsentSweepProperties {

    /**
     * Master switch. False, so the bean does not exist until somebody turns it on for an
     * environment: the sweep writes rows people will see on their attendance.
     */
    private boolean enabled = false;

    /**
     * When a pass runs, as a Spring cron expression. Every half hour, so an absence lands within
     * half an hour of its cut-off.
     */
    private String cron = "0 */30 * * * *";

    /**
     * The zone shift times are read in, and the cron with them. No organization records a zone of
     * its own yet, so every organization's shifts are read in this one.
     */
    private String zone = "Asia/Kolkata";
}
