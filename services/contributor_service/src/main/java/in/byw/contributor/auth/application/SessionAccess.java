package in.byw.contributor.auth.application;

import java.util.UUID;

public interface SessionAccess {
    boolean contributorMayUseSession(UUID contributorId);
}
