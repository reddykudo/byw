package in.byw.order.catalogue.adapter.web;

import java.util.List;
import java.util.UUID;
import in.byw.order.catalogue.application.CatalogueItems;
import in.byw.order.catalogue.application.CatalogueEvents;
import in.byw.order.catalogue.application.CatalogueService;
import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.api.ApiResponses;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(CatalogueControllerTest.Fixtures.class)
class CatalogueControllerTest {
    private static final String PATH = "/api/v1/appreciation-items";
    @Autowired CatalogueItems repository;
    private MockMvc mvc;

    @TestConfiguration
    static class Fixtures {
        @Bean CatalogueItems repository() {
            return mock(CatalogueItems.class);
        }

        @Bean CatalogueController controller(CatalogueItems repository, ApiResponses responses) {
            return new CatalogueController(new CatalogueService(repository, mock(CatalogueEvents.class)), responses);
        }
    }

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        reset(repository);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
    }

    @Test
    void exposesOnlyPublicFieldsAndPreservesRepositoryOrder() throws Exception {
        var tea = new AppreciationItem(UUID.randomUUID(), "Tea", "🍵", 1000);
        var dosa = new AppreciationItem(UUID.randomUUID(), "Dosa", "🥞", 2000);
        when(repository.activeItems()).thenReturn(List.of(tea, dosa));
        mvc.perform(get(PATH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("APPRECIATION_ITEMS_FETCHED"))
                .andExpect(jsonPath("$.data.currency").value("INR"))
                .andExpect(jsonPath("$.data.items[0].id").value(tea.id().toString()))
                .andExpect(jsonPath("$.data.items[0].priceInPaise").value(1000))
                .andExpect(jsonPath("$.data.items[1].name").value("Dosa"))
                .andExpect(jsonPath("$.data.items[1].version").doesNotExist());
        verify(repository).activeItems();
        verifyNoMoreInteractions(repository);
    }

    @Test
    void emptyListIsSuccessful() throws Exception {
        when(repository.activeItems()).thenReturn(List.of());
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void rejectsBodyOrQueryBeforeRepositoryAccess() throws Exception {
        mvc.perform(get(PATH).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get(PATH).queryParam("limit", "20")).andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }

    @Test
    void acceptsTwentyItemsAndFailsInsteadOfTruncatingTwentyOne() throws Exception {
        var item = new AppreciationItem(UUID.randomUUID(), "Tea", "🍵", 10000);
        when(repository.activeItems()).thenReturn(java.util.Collections.nCopies(20, item))
                .thenReturn(java.util.Collections.nCopies(21, item));
        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(20));
        mvc.perform(get(PATH)).andExpect(status().isInternalServerError());
    }

    @Test
    void mapsDatabaseFailureToUnavailable() throws Exception {
        when(repository.activeItems()).thenThrow(new in.byw.order.catalogue.application.CatalogueFailure.Unavailable());
        mvc.perform(get(PATH)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }
}
