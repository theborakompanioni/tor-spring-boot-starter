package org.tbk.tor.spring.config;

import org.springframework.boot.autoconfigure.condition.ConditionMessage;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.tbk.tor.spring.config.TorAutoConfigProperties.Mode;

/**
 * Matches if Tor is provided in the given mode. Reads the mode like {@link TorAutoConfigProperties#mode()}: a comparison of
 * the plain text would take e.g. {@code "external "} for another mode, and an application that is meant to use an external
 * Tor would be published.
 */
abstract class OnModeCondition extends SpringBootCondition {
    private static final String PROPERTY = TorAutoConfigProperties.PREFIX + ".mode";

    private final Mode requiredMode;

    private OnModeCondition(Mode requiredMode) {
        this.requiredMode = requiredMode;
    }

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Mode mode = Binder.get(context.getEnvironment()).bind(PROPERTY, Mode.class).orElse(Mode.EMBEDDED);
        return new ConditionOutcome(mode == requiredMode,
                ConditionMessage.forCondition("Tor mode").because("'" + PROPERTY + "' is " + mode));
    }

    static final class Embedded extends OnModeCondition {
        Embedded() {
            super(Mode.EMBEDDED);
        }
    }

    static final class External extends OnModeCondition {
        External() {
            super(Mode.EXTERNAL);
        }
    }
}
