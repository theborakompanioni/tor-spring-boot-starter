package org.tbk.tor.spring.actuate.health;

import lombok.extern.slf4j.Slf4j;
import org.slf4j.event.Level;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Logs when something breaks and when it recovers: health is checked often, each result would be too much.
 */
@Slf4j
final class StatusChangeLog {
    private final String subject;
    private final AtomicReference<Status> lastStatus = new AtomicReference<>();

    StatusChangeLog(String subject) {
        this.subject = subject;
    }

    void update(Health health) {
        Status status = health.getStatus();
        Status previous = lastStatus.getAndSet(status);
        boolean isDown = Status.DOWN.equals(status);
        if (isDown != Status.DOWN.equals(previous)) {
            log.atLevel(isDown ? Level.WARN : Level.INFO).log("{} is {}: {}", subject, status, health.getDetails());
        }
    }
}
