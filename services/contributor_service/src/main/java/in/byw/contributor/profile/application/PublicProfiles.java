package in.byw.contributor.profile.application;

import java.util.Optional;

public interface PublicProfiles {
    Optional<PublicProfile> findActive(String username);
}
