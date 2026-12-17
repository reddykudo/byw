package in.byw.order;

import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class OrderApplicationTest {
    @Test
    void applicationProvidesUtcClock(@Autowired Clock clock) {
        assertEquals(ZoneOffset.UTC, clock.getZone());
    }
}
