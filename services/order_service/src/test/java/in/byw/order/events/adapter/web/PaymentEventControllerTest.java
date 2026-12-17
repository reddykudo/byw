package in.byw.order.events.adapter.web;

import in.byw.order.api.ApiResponses;
import in.byw.order.events.application.PaymentEventService;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"PAYMENT_TO_ORDER_KEY=ppppppppppppppppppppppppppppppppppppppppppp",
        "CONTRIBUTOR_TO_ORDER_KEY=ccccccccccccccccccccccccccccccccccccccccccc"})
@Import(PaymentEventControllerTest.Fixtures.class)
class PaymentEventControllerTest {
    @TestConfiguration
    static class Fixtures {
        @Bean PaymentEventService paymentEvents() { return mock(PaymentEventService.class); }
        @Bean PaymentEventController controller(PaymentEventCodec codec, PaymentEventService service, ApiResponses responses) {
            return new PaymentEventController(codec, service, responses);
        }
    }

    @Autowired PaymentEventService service;

    @Test
    void paymentOnlyAndStrictRequestLimits(@Autowired WebApplicationContext context) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String path = "/internal/v1/orders/payment-events";
        String header = "X-Internal-API-Key";
        String payment = "p".repeat(43);
        mvc.perform(post(path).contentType("application/json")).andExpect(status().isUnauthorized());
        mvc.perform(post(path).contentType("application/json").header(header, "c".repeat(43))).andExpect(status().isForbidden());
        mvc.perform(post(path).contentType("application/json").header(header, payment).content("x".repeat(4097)))
                .andExpect(status().is(413));
        mvc.perform(post(path).contentType("application/json").header(header, payment).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).contentType("application/json").header(header, payment).header("Idempotency-Key", "extra"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
