package com.example.price.product;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Test-only failure injection (SPEC §4.2). Disabled unless {@code price.fault-injection.enabled=true},
 * which is set only in the dev/test/bench profiles. In the default profile every call is a no-op.
 */
@Component
public class FaultInjector {

    private final boolean enabled;

    public FaultInjector(@Value("${price.fault-injection.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() { return enabled; }

    /**
     * Called right AFTER an UPDATE statement has executed, so earlier and current updates are really applied
     * inside the transaction before the exception is raised.
     *
     * @param ordinal 1-based ordinal of the update within the whole save operation (see SaveCommand#ordinalOffset)
     */
    public void afterUpdate(Integer failAt, int ordinal) {
        if (enabled && failAt != null && failAt == ordinal) {
            throw new InjectedFaultException("Injected failure after update #" + ordinal);
        }
    }

    public static class InjectedFaultException extends RuntimeException {
        public InjectedFaultException(String message) { super(message); }
    }
}
