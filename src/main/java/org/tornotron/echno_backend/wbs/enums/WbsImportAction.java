package org.tornotron.echno_backend.wbs.enums;

/** What importing one sheet row does to the project's WBS. */
public enum WbsImportAction {
    /** No element has the row's WBS code yet; one is created. */
    CREATE,
    /** An element has the code and at least one filled cell differs from it; those fields change. */
    UPDATE,
    /** An element has the code and every filled cell already matches it; nothing is written. */
    UNCHANGED
}
