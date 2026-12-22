package in.byw.order.whatsapp.configuration;

import in.byw.order.privacy.FieldEncryption;
import in.byw.order.whatsapp.application.WhatsAppService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WhatsAppConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WhatsAppConfiguration.class)
            .withBean(DataSource.class, () -> mock(DataSource.class))
            .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(FieldEncryption.class, () -> new FieldEncryption(1, Map.of(1, new byte[32])));

    @Test
    void requiresExplicitSandboxOptIn() {
        runner.withPropertyValues("spring.profiles.active=sandbox,razorpay-test")
                .run(context -> assertThat(context).doesNotHaveBean(WhatsAppService.class));
        runner.withPropertyValues("spring.profiles.active=sandbox,razorpay-test,production", "whatsapp.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(WhatsAppService.class));
        runner.withPropertyValues("spring.profiles.active=sandbox,razorpay-test", "whatsapp.enabled=true",
                "WHATSAPP_GRAPH_VERSION=v1.0", "WHATSAPP_PHONE_NUMBER_ID=123", "WHATSAPP_ACCESS_TOKEN=fixture",
                "WHATSAPP_TEMPLATE=thanks", "WHATSAPP_LANGUAGE=en_IN")
                .run(context -> assertThat(context).hasSingleBean(WhatsAppService.class));
    }
}
