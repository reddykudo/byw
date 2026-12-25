package in.byw.contributor.profile.adapter.web;

import in.byw.contributor.profile.application.ContributorProfile;
import in.byw.contributor.profile.application.ProfileUpdate;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ProfileUpdateParser {
    private static final Logger logger = LoggerFactory.getLogger(ProfileUpdateParser.class);
    private static final JsonMapper PROFILE_JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private ProfileUpdateParser() {}

    static ProfileUpdate parse(String profileJson, MultipartFile picture) {
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                .addKeyValue("step", "started").log("profile_patch_parsing_started");
        JsonNode update = parseProfile(profileJson);
        validate(update, picture);
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                .addKeyValue("step", "structure_checked").log("profile_patch_structure_checked");
        byte[] bytes = null;
        if (picture != null && !picture.isEmpty()) {
            try {
                logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                        .addKeyValue("step", "reading_picture").log("contributor_step");
                bytes = picture.getBytes();
            } catch (IOException failure) {
                logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "picture_read_failed")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        }
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                .addKeyValue("step", "mapping_patch").log("contributor_step");
        ProfileUpdate changes = toUpdate(update, bytes);
        logger.atInfo().addKeyValue("layer", "validation").addKeyValue("operation", "parse")
                .addKeyValue("step", "parsed").log("profile_patch_parsed");
        return changes;
    }

    private static ProfileUpdate toUpdate(JsonNode update, byte[] bytes) {
        if (update == null) return new ProfileUpdate(false, null, false, null, null, bytes);
        List<ContributorProfile.SocialLink> links = null;
        if (update.has("socialLinks")) {
            links = parseLinks(update.get("socialLinks"));
        }
        // Presence flags distinguish an omitted field from an explicit null that clears it.
        String biography = update.hasNonNull("biography") ? update.get("biography").stringValue() : null;
        String secondaryPhone = update.hasNonNull("secondaryPhone") ? update.get("secondaryPhone").stringValue() : null;
        return new ProfileUpdate(update.has("biography"), biography,
                update.has("secondaryPhone"), secondaryPhone, links, bytes);
    }

    private static JsonNode parseProfile(String profileJson) {
        if (profileJson == null) return null;
        try {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseProfile")
                    .addKeyValue("step", "decoding_json").log("contributor_step");
            return PROFILE_JSON.readTree(profileJson);
        } catch (RuntimeException invalidJson) {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseProfile")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_json")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static void validate(JsonNode update, MultipartFile picture) {
        if (update != null && (!update.isObject() || (update.isEmpty() && (picture == null || picture.isEmpty())))) {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_patch")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (update != null) {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                    .addKeyValue("step", "checking_editable_fields").log("contributor_step");
            Set<String> allowed = Set.of("biography", "secondaryPhone", "socialLinks");
            update.propertyNames().forEach(field -> {
                if (!allowed.contains(field)) {
                    logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                            .addKeyValue("step", "rejected").addKeyValue("reason", "unknown_property")
                            .log("contributor_input_rejected");
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                }
            });
            if (update.has("biography") && !update.get("biography").isNull()) {
                logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                        .addKeyValue("step", "checking_biography_type").log("contributor_step");
                JsonNode biography = update.get("biography");
                if (!biography.isTextual()) {
                    logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                            .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_biography_type")
                            .log("contributor_input_rejected");
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                }
            }
            if (update.has("secondaryPhone") && !update.get("secondaryPhone").isNull()) {
                logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                        .addKeyValue("step", "checking_phone_type").log("contributor_step");
                JsonNode phone = update.get("secondaryPhone");
                if (!phone.isTextual()) {
                    logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                            .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_phone_type")
                            .log("contributor_input_rejected");
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
                }
            }
        }
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                .addKeyValue("step", "checking_picture_size").log("contributor_step");
        if (picture != null && picture.getSize() > 5L * 1024 * 1024) {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "validate")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "picture_too_large")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static List<ContributorProfile.SocialLink> parseLinks(JsonNode links) {
        var parsed = new ArrayList<ContributorProfile.SocialLink>();
        if (!links.isArray() || links.size() > 10) {
            logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseLinks")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_links")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseLinks")
                .addKeyValue("step", "checking_link_structure").log("contributor_step");
        for (JsonNode link : links) {
            if (!link.isObject() || link.size() != 3 || !link.hasNonNull("platform") || !link.hasNonNull("url")
                    || !link.has("displayName") || !link.get("platform").isTextual()
                    || !link.get("url").isTextual()
                    || (!link.get("displayName").isNull() && !link.get("displayName").isTextual())) {
                logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseLinks")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_link_shape")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            parsed.add(new ContributorProfile.SocialLink(link.get("platform").textValue(),
                    link.get("url").textValue(), link.get("displayName").textValue()));
        }
        logger.atDebug().addKeyValue("layer", "validation").addKeyValue("operation", "parseLinks")
                .addKeyValue("step", "links_parsed").log("contributor_step");
        return List.copyOf(parsed);
    }
}
