package in.byw.contributor.profile.application;



public interface ProfileImages {
    String store(byte[] picture);
    void discard(String key);
}
