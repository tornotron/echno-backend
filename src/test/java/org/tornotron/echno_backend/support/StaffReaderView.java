package org.tornotron.echno_backend.support;

import org.tornotron.echno_backend.common.service.ReaderView;
import org.tornotron.echno_backend.organization.Organization;

/**
 * The reader view of a member of staff, who sees every record as it is: for the tests of services that
 * return tasks, projects, WBS elements and organizations without being about who may see what. The
 * tests that are about it use the real {@link ReaderView} over the access matrix.
 */
public class StaffReaderView extends ReaderView {

    public StaffReaderView() {
        super(null, null, null);
    }

    @Override
    public Reader reader() {
        return Reader.EVERYTHING;
    }

    @Override
    public boolean readsDirectoryOf(Organization organization, Long userId) {
        return true;
    }
}
