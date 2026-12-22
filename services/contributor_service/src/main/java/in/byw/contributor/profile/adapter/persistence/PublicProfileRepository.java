package in.byw.contributor.profile.adapter.persistence;

import in.byw.contributor.profile.application.PublicPictureService;
import in.byw.contributor.profile.application.PublicProfile;
import in.byw.contributor.profile.application.PublicProfiles;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class PublicProfileRepository implements PublicProfiles, PublicPictureService.Ownership {
    private static final Logger logger = LoggerFactory.getLogger(PublicProfileRepository.class);

    private static final String SELECT_PUBLIC_PROFILE = """
            SELECT contributor.id, contributor.username, contributor.full_name, profile.profile_picture_key,
                   profile.biography, category.code, category.name
              FROM contributors contributor
              JOIN contributor_profiles profile ON profile.contributor_id = contributor.id
                   AND profile.deleted_at IS NULL
              JOIN contributor_categories category ON category.id = contributor.category_id
             WHERE contributor.username = ? AND contributor.status = 'ACTIVE'
                   AND contributor.deleted_at IS NULL
            """;
    private static final String SELECT_ACTIVE_LINKS = """
            SELECT platform, url, display_name
              FROM contributor_social_links
             WHERE contributor_id = ? AND is_active AND deleted_at IS NULL
             ORDER BY created_at, id
            """;
    private final DataSource database;

    PublicProfileRepository(DataSource database) {
        this.database = database;
    }

    @Override
    public Optional<PublicProfile> findActive(String username) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                .addKeyValue("step", "started").log("public_profile_query_started");
        try (var connection = database.getConnection()) {
            logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "configuring_read_only").log("contributor_step");
            connection.setReadOnly(true);
            UUIDProjection projection;
            try (var statement = connection.prepareStatement(SELECT_PUBLIC_PROFILE)) {
                statement.setString(1, username);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                                .addKeyValue("step", "completed").log("public_profile_query_completed");
                        return Optional.empty();
                    }
                    logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                            .addKeyValue("step", "mapping_profile").log("contributor_step");
                    projection = new UUIDProjection(rows.getObject("id", java.util.UUID.class),
                            rows.getString("username"), rows.getString("full_name"),
                            PublicProfile.pictureUrl(rows.getString("profile_picture_key")),
                            rows.getString("biography"),
                            new PublicProfile.Category(rows.getString("code"), rows.getString("name")));
                }
            }
            logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "loading_links").log("contributor_step");
            List<PublicProfile.SocialLink> links = new ArrayList<>();
            try (var statement = connection.prepareStatement(SELECT_ACTIVE_LINKS)) {
                statement.setObject(1, projection.contributorId());
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        links.add(new PublicProfile.SocialLink(rows.getString("platform"), rows.getString("url"),
                                rows.getString("display_name")));
                        if (links.size() > 10) throw new IllegalStateException("Too many active social links");
                    }
                }
            }
            logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "completed").log("public_profile_query_completed");
            return Optional.of(new PublicProfile(projection.username(), projection.fullName(),
                    projection.profilePictureUrl(), projection.biography(), projection.category(), List.copyOf(links)));
        } catch (SQLException failure) {
            logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "query_failed").log("contributor_step");
            throw new UncategorizedSQLException("Read public profile", null, failure);
        }
    }

    private record UUIDProjection(java.util.UUID contributorId, String username, String fullName,
                                  String profilePictureUrl, String biography, PublicProfile.Category category) {}

    @Override
    public boolean isPublic(String key) {
        logger.atDebug().addKeyValue("operation", "publicPicture").log("checking_picture_visibility");
        String sql = """
                SELECT 1 FROM contributor_profiles p JOIN contributors c ON c.id = p.contributor_id
                WHERE p.profile_picture_key = ? AND p.deleted_at IS NULL
                  AND c.status = 'ACTIVE' AND c.deleted_at IS NULL LIMIT 1
                """;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            try (var rows = statement.executeQuery()) {
                return rows.next();
            }
        } catch (SQLException failure) {
            throw new UncategorizedSQLException("Check public picture", null, failure);
        }
    }
}
