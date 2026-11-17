package com.community.discussion.auth;

import com.community.discussion.user.User;
import com.community.discussion.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Pure unit tests (no Spring, no database): what the login flow does and does not do. */
class AuthServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final TokenService tokens = mock(TokenService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-03-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void anUnknownEmailStillCostsOneBcryptCompareAgainstTheDummyHash() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("dummy-hash");
        AuthService service = new AuthService(users, encoder, tokens, clock);
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("nobody@example.com", "whatever pw"))
                .isInstanceOf(InvalidCredentialsException.class);

        verify(encoder, times(1)).matches("whatever pw", "dummy-hash");
        verifyNoInteractions(tokens);
    }

    @Test
    void aWrongPasswordFailsWithTheSameExceptionAfterOneCompareAgainstTheRealHash() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("dummy-hash");
        AuthService service = new AuthService(users, encoder, tokens, clock);
        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(user.getPasswordHash()).thenReturn("real-hash");
        when(users.findByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("wrong", "real-hash")).thenReturn(false);

        assertThatThrownBy(() -> service.login("a@example.com", "wrong"))
                .isInstanceOf(InvalidCredentialsException.class)
                .hasMessage("Invalid email or password.");

        verify(encoder, times(1)).matches("wrong", "real-hash");
        verify(encoder, never()).matches("wrong", "dummy-hash");
        verifyNoInteractions(tokens);
    }

    @Test
    void theRightPasswordIssuesATokenForThatUser() {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("dummy-hash");
        AuthService service = new AuthService(users, encoder, tokens, clock);
        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(user.getPasswordHash()).thenReturn("real-hash");
        when(users.findByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("right", "real-hash")).thenReturn(true);
        TokenResponse issued = TokenResponse.bearer("jwt", 86_400);
        when(tokens.issue(7L)).thenReturn(issued);

        assertThat(service.login("a@example.com", "right")).isSameAs(issued);
    }

    /** A malformed dummy hash would make the unknown-email path fast (and log a warning); it must be a real BCrypt hash. */
    @Test
    void theDummyHashIsAGenuineBcryptHashAtTheSameCost() {
        PasswordEncoder encoder = spy(new BCryptPasswordEncoder());
        AuthService service = new AuthService(users, encoder, tokens, clock);
        when(users.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("nobody@example.com", "pw")).isInstanceOf(InvalidCredentialsException.class);

        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(encoder).matches(org.mockito.ArgumentMatchers.eq("pw"), hash.capture());
        assertThat(hash.getValue()).matches("^\\$2[aby]\\$10\\$.{53}$");
    }
}
