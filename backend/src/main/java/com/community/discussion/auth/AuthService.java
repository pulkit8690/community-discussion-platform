package com.community.discussion.auth;

import com.community.discussion.user.User;
import com.community.discussion.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.time.Clock;

@Service
public class AuthService {

    /** MySQL error code for a duplicate key (ER_DUP_ENTRY). */
    private static final int MYSQL_DUPLICATE_ENTRY = 1062;
    private static final String EMAIL_UNIQUE_KEY = "uq_users_email";
    private static final String USERNAME_UNIQUE_KEY = "uq_users_username";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;
    private final Clock clock;
    /** A real BCrypt hash of a throwaway password, used so an unknown email still costs one BCrypt compare. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenService tokens, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("not-a-real-password-used-only-for-timing");
    }

    /**
     * Inserts without a "does it exist?" pre-check. The unique key is the only thing that is race-free,
     * so two concurrent registrations of one email always end as one success and one
     * {@link EmailAlreadyRegisteredException} (409), never a 500. BCrypt runs before the insert,
     * outside any transaction.
     */
    public User register(String normalizedEmail, String username, String rawPassword) {
        User user = new User(normalizedEmail, username, passwordEncoder.encode(rawPassword), clock.instant());
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            if (isDuplicateKey(e, EMAIL_UNIQUE_KEY)) {
                throw new EmailAlreadyRegisteredException();
            }
            if (isDuplicateKey(e, USERNAME_UNIQUE_KEY)) {
                throw new UsernameTakenException();
            }
            throw e;
        }
    }

    /**
     * Unknown email and wrong password take the same path: exactly one BCrypt compare (against the
     * dummy hash when the user does not exist) and the same exception, so neither the response nor
     * the timing reveals whether the account exists.
     */
    public TokenResponse login(String normalizedEmail, String rawPassword) {
        User user = users.findByEmail(normalizedEmail).orElse(null);
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        boolean matches = passwordEncoder.matches(rawPassword, hash);
        if (user == null || !matches) {
            throw new InvalidCredentialsException();
        }
        return tokens.issue(user.getId());
    }

    private static boolean isDuplicateKey(Throwable error, String keyName) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && sql.getErrorCode() == MYSQL_DUPLICATE_ENTRY
                    && sql.getMessage() != null && sql.getMessage().contains(keyName)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
