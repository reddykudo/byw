package in.byw.contributor.operator.application;

import java.util.List;
import java.util.UUID;

public interface OperatorStore {
    record Category(UUID categoryId, String name) {}
    record Contributor(UUID contributorId, String username, String fullName, UUID categoryId,
                       String status, long version) {}
    record Contacts(byte[] email, byte[] emailHash, byte[] primary, byte[] primaryHash, byte[] secondary) {}

    List<Category> categories();
    List<Contributor> search(String prefix, int offset);
    Contributor find(UUID id, boolean lock);
    void create(UUID id, String name, String username, UUID category, Contacts contacts, String hash);
    void profile(UUID id, String key, String biography);
    void edit(UUID id, String name, UUID category);
    void status(UUID id, String status);
    void reset(UUID id, String hash);
    void revokeSessions(UUID id);
}
