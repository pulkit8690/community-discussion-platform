package com.community.discussion.answer;

import com.community.discussion.common.BadInputException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The HTTP edge: the 429 with Retry-After, and a disabled feature that does not use up any of the budget. */
class AnswerControllerTest {

    private final AnswerService service = mock(AnswerService.class);
    private final AnswerRateLimiter limiter = mock(AnswerRateLimiter.class);
    private final ClientKeyResolver clients = mock(ClientKeyResolver.class);
    private final AnswerController controller = new AnswerController(service, limiter, clients);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void overTheLimitIs429WithRetryAfterAndAProblemBody() {
        when(service.enabled()).thenReturn(true);
        when(clients.keyFor(any(), any())).thenReturn("ip:1.2.3.4");
        when(limiter.tryAcquire("ip:1.2.3.4")).thenReturn(new AnswerRateLimiter.Decision(false, 37));

        ResponseEntity<?> response = controller.answer("how do I cache", request, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("37");
        assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        verify(service, never()).answer(any());
    }

    @Test
    void withinTheLimitItAnswers() {
        when(service.enabled()).thenReturn(true);
        when(clients.keyFor(any(), any())).thenReturn("user:5");
        when(limiter.tryAcquire("user:5")).thenReturn(new AnswerRateLimiter.Decision(true, 30));
        when(service.answer("how do I cache")).thenReturn(AnswerResponse.noAnswer("m"));

        ResponseEntity<?> response = controller.answer("  how do I cache  ", request, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((AnswerResponse) response.getBody()).status()).isEqualTo(AnswerStatus.NO_ANSWER);
    }

    @Test
    void aDisabledFeatureAnswersDisabledAndNeverTouchesTheLimiter() {
        when(service.enabled()).thenReturn(false);
        ResponseEntity<?> response = controller.answer("how do I cache", request, null);
        assertThat(((AnswerResponse) response.getBody()).status()).isEqualTo(AnswerStatus.DISABLED);
        verifyNoInteractions(limiter, clients);
        verify(service, never()).answer(eq("how do I cache"));
    }

    @Test
    void aBadQueryIs400BeforeAnythingElse() {
        assertThatThrownBy(() -> controller.answer("x", request, null)).isInstanceOf(BadInputException.class);
        assertThatThrownBy(() -> controller.answer(null, request, null)).isInstanceOf(BadInputException.class);
        verifyNoInteractions(limiter, service);
    }
}
