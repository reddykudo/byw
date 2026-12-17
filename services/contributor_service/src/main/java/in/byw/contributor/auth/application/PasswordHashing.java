package in.byw.contributor.auth.application;



public interface PasswordHashing {
    boolean matches(String password, String hash);
    String encode(String password);
}
