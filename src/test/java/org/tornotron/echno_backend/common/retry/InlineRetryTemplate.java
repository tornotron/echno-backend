package org.tornotron.echno_backend.common.retry;

import org.mockito.Mockito;

import java.util.function.Supplier;

/**
 * A {@link TransactionRetryTemplate} for unit tests that runs the work once, inline, with no
 * transaction of its own: for services whose collaborators are mocks.
 */
public final class InlineRetryTemplate {

    private InlineRetryTemplate() {
    }

    public static TransactionRetryTemplate create() {
        return Mockito.mock(TransactionRetryTemplate.class, invocation -> {
            Object last = invocation.getArguments().length == 0
                    ? null
                    : invocation.getArgument(invocation.getArguments().length - 1);
            if (last instanceof Supplier<?> work) {
                return work.get();
            }
            if (last instanceof Runnable work) {
                work.run();
            }
            return null;
        });
    }
}
