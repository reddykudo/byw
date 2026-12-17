package in.byw.contributor.api;

import java.beans.PropertyEditorSupport;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.type.LogicalType;

@Configuration(proxyBeanMethods = false)
@ControllerAdvice
class ApiInput {
    private static final Logger logger = LoggerFactory.getLogger(ApiInput.class);

    private static final Pattern UUID_V4 = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}",
            Pattern.CASE_INSENSITIVE);

    @InitBinder
    void bindUuid(WebDataBinder binder) {
        // Avoid the default UUID editor, which accepts shortened groups and trims input.
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "bindUuid")
                .addKeyValue("step", "registering_uuid_editor").log("contributor_step");
        binder.registerCustomEditor(UUID.class, new PropertyEditorSupport() {
            @Override
            public void setAsText(String value) {
                if (!UUID_V4.matcher(value).matches()) {
                    logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "bindUuid")
                            .addKeyValue("step", "uuid_rejected").log("contributor_step");
                    throw new IllegalArgumentException("Expected UUIDv4");
                }
                logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "bindUuid")
                        .addKeyValue("step", "uuid_validated").log("contributor_step");
                setValue(UUID.fromString(value));
            }
        });
    }

    @Bean
    JsonMapperBuilderCustomizer strictApiJson() {
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "strictApiJson")
                .addKeyValue("step", "configuring_strict_json").log("contributor_step");
        SimpleModule identifiers = new SimpleModule();
        identifiers.addDeserializer(UUID.class, new UuidDeserializer());
        return builder -> builder
                .addModule(identifiers)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .withCoercionConfig(LogicalType.Textual, config -> {
                    config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
                    config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
                    config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
                });
    }

    private static final class UuidDeserializer extends ValueDeserializer<UUID> {
        @Override
        public UUID deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING) || !UUID_V4.matcher(parser.getString()).matches()) {
                return context.reportInputMismatch(UUID.class, "Expected UUIDv4");
            }
            return UUID.fromString(parser.getString());
        }
    }
}
