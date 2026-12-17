package in.byw.contributor.api;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class ApiContractTest {
    @Autowired
    JsonMapper mapper;

    record Input(UUID orderId, long amountInPaise, String name, boolean consent) {}

    @Test
    void normalizesUppercaseUuidAndKeepsExactPaise() {
        Input input = mapper.readValue("""
                {"orderId":"550E8400-E29B-41D4-A716-446655440002","amountInPaise":9223372036854775807,
                 "name":"Tea","consent":false}
                """, Input.class);
        assertEquals("550e8400-e29b-41d4-a716-446655440002", input.orderId().toString());
        assertEquals(Long.MAX_VALUE, input.amountInPaise());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "550e8400-e29b-11d4-a716-446655440002", "550e8400-e29b-41d4-0716-446655440002",
        " 550e8400-e29b-41d4-a716-446655440002", "550e8400-e29b-41d4-a716-446655440002 ",
        "1-2-4000-a000-3", "AAAAAAAAAAAAAAAAAAAAAA=="
    })
    void rejectsNoncanonicalIdentifiers(String value) {
        assertThrows(JacksonException.class, () -> mapper.readValue(mapper.writeValueAsString(value), UUID.class));
    }

    @Test
    void rejectsEmptyStringsForOptionalNumbersAndBooleans() {
        assertThrows(JacksonException.class, () -> mapper.readValue("\"\"", Long.class));
        assertThrows(JacksonException.class, () -> mapper.readValue("\"\"", Boolean.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{'amountInPaise':1,'consent':true,'extra':0}",
        "{'amountInPaise':1,'consent':true,'consent':false}",
        "{'amountInPaise':1,'consent':true} {}",
        "{'amountInPaise':'1','consent':true}",
        "{'amountInPaise':1.0,'consent':true}",
        "{'amountInPaise':9223372036854775808,'consent':true}",
        "{'amountInPaise':null,'consent':true}",
        "{'amountInPaise':1,'consent':1}",
        "{'amountInPaise':1,'consent':'false'}",
        "{'amountInPaise':1,'consent':false,'name':12}"
    })
    void rejectsAmbiguousOrCoercedInput(String input) {
        String json = input.replace("'", "\"");
        assertThrows(JacksonException.class, () -> mapper.readValue(json, Input.class));
    }
}
