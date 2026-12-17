package in.byw.contributor.profile.adapter.persistence;

import in.byw.contributor.privacy.FieldEncryption;
import in.byw.contributor.profile.application.ContributorProfile;
import in.byw.contributor.profile.application.ContributorProfiles;
import in.byw.contributor.profile.application.PublicProfile;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class ContributorProfileRepository implements ContributorProfiles {
    private static final Logger logger = LoggerFactory.getLogger(ContributorProfileRepository.class);

    private final JdbcTemplate jdbc;
    private final FieldEncryption encryption;

    ContributorProfileRepository(DataSource dataSource, FieldEncryption encryption) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.encryption = encryption;
    }

    @Override
    public ContributorProfile findActive(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                .addKeyValue("step", "started").log("own_profile_query_started");
        var profiles = jdbc.query("""
                SELECT c.id, c.full_name, c.username, c.email_encrypted, c.primary_phone_encrypted,
                       c.secondary_phone_encrypted, c.status, p.biography, p.profile_picture_key,
                       category.code AS category_code, category.name AS category_name
                  FROM contributors c
                  JOIN contributor_profiles p ON p.contributor_id = c.id AND p.deleted_at IS NULL
                  JOIN contributor_categories category ON category.id = c.category_id AND category.deleted_at IS NULL
                 WHERE c.id = ? AND c.deleted_at IS NULL AND c.status IN ('ACTIVE', 'INACTIVE')
                """, (row, index) -> {
            UUID id = row.getObject("id", UUID.class);
            byte[] secondaryPhone = row.getBytes("secondary_phone_encrypted");
            logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "reading_social_links").log("contributor_step");
            List<ContributorProfile.SocialLink> links = jdbc.query("""
                    SELECT platform, url, display_name FROM contributor_social_links
                     WHERE contributor_id = ? AND is_active AND deleted_at IS NULL ORDER BY created_at, id
                    """, (link, linkIndex) -> new ContributorProfile.SocialLink(link.getString("platform"),
                    link.getString("url"), link.getString("display_name")), id);
            logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                    .addKeyValue("step", "mapping_profile").log("contributor_step");
            return new ContributorProfile(id, row.getString("full_name"), row.getString("username"),
                    encryption.decrypt(id, "email", row.getBytes("email_encrypted")),
                    encryption.decrypt(id, "primary_phone", row.getBytes("primary_phone_encrypted")),
                    secondaryPhone == null ? null : encryption.decrypt(id, "secondary_phone", secondaryPhone),
                    row.getString("status"), new ContributorProfile.Category(row.getString("category_code"),
                    row.getString("category_name")), row.getString("biography"),
                    PublicProfile.pictureUrl(row.getString("profile_picture_key")), links);
        }, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "findActive")
                .addKeyValue("step", "completed").log("own_profile_query_completed");
        return profiles.isEmpty() ? null : profiles.getFirst();
    }

    @Override
    public void lockContributor(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "lockContributor")
                .addKeyValue("step", "lock_started").log("profile_row_lock_started");
        jdbc.queryForObject("SELECT id FROM contributors WHERE id=? AND deleted_at IS NULL FOR UPDATE", UUID.class,
                contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "lockContributor")
                .addKeyValue("step", "lock_completed").log("profile_row_lock_completed");
    }

    @Override
    public void updateBiography(UUID contributorId, String biography) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updateBiography")
                .addKeyValue("step", "started").log("biography_update_started");
        jdbc.update("UPDATE contributor_profiles SET biography=?,updated_at=CURRENT_TIMESTAMP,version=version+1 "
                + "WHERE contributor_id=? AND deleted_at IS NULL", biography, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "updateBiography")
                .addKeyValue("step", "completed").log("biography_update_completed");
    }

    @Override
    public void updatePictureKey(UUID contributorId, String pictureKey) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updatePictureKey")
                .addKeyValue("step", "started").log("picture_reference_update_started");
        jdbc.update("UPDATE contributor_profiles SET profile_picture_key=?,updated_at=CURRENT_TIMESTAMP,"
                + "version=version+1 WHERE contributor_id=? AND deleted_at IS NULL", pictureKey, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "updatePictureKey")
                .addKeyValue("step", "completed").log("picture_reference_update_completed");
    }

    @Override
    public void updateSecondaryPhone(UUID contributorId, String secondaryPhone) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updateSecondaryPhone")
                .addKeyValue("step", "started").log("encrypted_phone_update_started");
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updateSecondaryPhone")
                .addKeyValue("step", "protecting_contact").log("contributor_step");
        byte[] encryptedPhone = encryption.encrypt(contributorId, "secondary_phone", secondaryPhone);
        jdbc.update("UPDATE contributors SET secondary_phone_encrypted=?,updated_at=CURRENT_TIMESTAMP,version=version+1 "
                + "WHERE id=? AND deleted_at IS NULL", encryptedPhone, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "updateSecondaryPhone")
                .addKeyValue("step", "completed").log("encrypted_phone_update_completed");
    }

    @Override
    public String primaryPhone(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "primaryPhone")
                .addKeyValue("step", "started").log("primary_phone_query_started");
        byte[] encryptedPhone = jdbc.queryForObject("SELECT primary_phone_encrypted FROM contributors WHERE id=?", byte[].class,
                contributorId);
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "primaryPhone")
                .addKeyValue("step", "reading_protected_contact").log("contributor_step");
        String phone = encryption.decrypt(contributorId, "primary_phone", encryptedPhone);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "primaryPhone")
                .addKeyValue("step", "completed").log("primary_phone_query_completed");
        return phone;
    }

    @Override
    public void clearSecondaryPhone(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "clearSecondaryPhone")
                .addKeyValue("step", "started").log("secondary_phone_clear_started");
        jdbc.update("UPDATE contributors SET secondary_phone_encrypted=NULL,updated_at=CURRENT_TIMESTAMP,"
                + "version=version+1 WHERE id=? AND deleted_at IS NULL", contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "clearSecondaryPhone")
                .addKeyValue("step", "completed").log("secondary_phone_clear_completed");
    }

    @Override
    public void replaceSocialLinks(UUID contributorId, List<ContributorProfile.SocialLink> links) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "replaceSocialLinks")
                .addKeyValue("step", "started").log("social_links_replacement_started");
        jdbc.update("UPDATE contributor_social_links SET is_active=false,deleted_at=CURRENT_TIMESTAMP,"
                + "updated_at=CURRENT_TIMESTAMP,version=version+1 WHERE contributor_id=? AND is_active AND deleted_at IS NULL",
                contributorId);
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "replaceSocialLinks")
                .addKeyValue("step", "inserting_replacement_links").log("contributor_step");
        for (var link : links) {
            jdbc.update("INSERT INTO contributor_social_links(id,contributor_id,platform,url,display_name) "
                            + "VALUES (?,?,?,?,?)", UUID.randomUUID(), contributorId, link.platform(), link.url(),
                    link.displayName());
        }
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "replaceSocialLinks")
                .addKeyValue("step", "completed").log("social_links_replacement_completed");
    }
}
