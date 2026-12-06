package com.drivescope;

import com.drivescope.controller.HealthController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailabilityBean;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.HttpStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;

class StartupReadinessTests {
    @Test void healthRespondsReadyOnlyAfterApplicationReadinessEvent() {
        var availability = new ApplicationAvailabilityBean();
        var controller = new HealthController(availability);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.health().getStatusCode());
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.ACCEPTING_TRAFFIC));
        assertEquals(HttpStatus.OK, controller.health().getStatusCode());
        availability.onApplicationEvent(new AvailabilityChangeEvent<>(this, ReadinessState.REFUSING_TRAFFIC));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, controller.health().getStatusCode());
    }
}
