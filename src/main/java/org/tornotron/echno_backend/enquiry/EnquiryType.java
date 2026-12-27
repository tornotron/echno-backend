package org.tornotron.echno_backend.enquiry;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Which public form an enquiry came from. */
public enum EnquiryType {
    @JsonProperty("contact")
    CONTACT,
    @JsonProperty("demo")
    DEMO
}
