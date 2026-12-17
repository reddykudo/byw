package in.byw.contributor.profile.adapter.web;

import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.profile.application.PublicProfile;
import in.byw.contributor.profile.application.PublicProfileService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(PublicProfileTest.Fixtures.class)
class PublicProfileTest {
    private static final String PATH = "/api/v1/public/contributors/";
    @Autowired PublicProfileService service;
    @Autowired JsonMapper mapper;
    private MockMvc mvc;

    @TestConfiguration
    static class Fixtures {
        @Bean @org.springframework.context.annotation.Primary PublicProfileService publicProfileService() {
            return mock(PublicProfileService.class);
        }

        @Bean PublicProfileController controller(PublicProfileService service, ApiResponses responses) {
            return new PublicProfileController(service, responses);
        }
    }

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
    }

    @Test
    void returnsOnlySixPublicFields() throws Exception {
        String picture = PublicProfile.pictureUrl(UUID.randomUUID() + ".webp");
        var category = new PublicProfile.Category("ARTS", "Arts");
        var link = new PublicProfile.SocialLink("GITHUB", "https://github.com/example", null);
        var profile = new PublicProfile("creator01", "Fixture", picture, null, category, List.of(link));
        when(service.getActiveProfile("creator01")).thenReturn(profile);
        var result = mvc.perform(get(PATH + "creator01")).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("CONTRIBUTOR_FETCHED"))
                .andExpect(jsonPath("$.data.socialLinks[0].platform").value("GITHUB"))
                .andReturn().getResponse();
        var data = mapper.readTree(result.getContentAsString()).get("data");
        assertEquals(6, data.size());
        for (String property : List.of("username", "fullName", "profilePictureUrl", "biography", "category", "socialLinks")) {
            assertTrue(data.has(property));
        }
    }

    @Test
    void unavailableContributorHasGenericResponse() throws Exception {
        when(service.getActiveProfile("creator01")).thenThrow(
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        mvc.perform(get(PATH + "creator01")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void rejectsInvalidInputsBeforeLookup() throws Exception {
        for (String username : List.of("short", "a".repeat(21), "BadName", "bad_name", "ábcdefg")) {
            mvc.perform(get(PATH + username)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(PATH + "creator01").queryParam("include", "email")).andExpect(status().isBadRequest());
        mvc.perform(get(PATH + "creator01").content("{}")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://github.com", "https://github.com.invalid", "javascript:alert(1)",
            "https://evil.example@github.com", "https://github.com:1234", "https://github.com\\@example.com"})
    void refusesUnsafeSocialLinks(String url) {
        assertThrows(IllegalArgumentException.class, () -> new PublicProfile.SocialLink("GITHUB", url, null));
    }

    @Test
    void refusesArbitraryStoragePaths() {
        assertThrows(IllegalStateException.class, () -> PublicProfile.pictureUrl("../image.webp"));
    }
}
