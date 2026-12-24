package in.byw.contributor.profile.application;

import java.io.IOException;
import java.util.Optional;

public record PublicPictureService(Ownership ownership, Storage storage) {
    public interface Ownership {
        boolean isPublic(String key);
    }

    public interface Storage {
        Optional<byte[]> readPicture(String key) throws IOException;
    }

    public Optional<byte[]> find(String key) throws IOException {
        if (!PublicProfile.validPictureKey(key) || !ownership.isPublic(key)) return Optional.empty();
        return storage.readPicture(key);
    }
}
