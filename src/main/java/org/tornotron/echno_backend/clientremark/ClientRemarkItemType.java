package org.tornotron.echno_backend.clientremark;

/** The kinds of item a client may leave a remark on. */
public enum ClientRemarkItemType {
    /** A task; its id is a number. */
    TASK("task"),
    /** An inspection; its id is a UUID. */
    INSPECTION("inspection"),
    /** A running (RA) or milestone contractor bill; its id is a UUID. */
    BILL("bill");

    private final String noun;

    ClientRemarkItemType(String noun) {
        this.noun = noun;
    }

    /** The item as a sentence names it: "task", "inspection", "bill". */
    public String noun() {
        return noun;
    }
}
