package com.community.discussion.answer;

import com.community.discussion.search.SearchResult;
import com.community.discussion.search.SearchService;
import com.community.discussion.support.FakeAnswerLlm;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The decisions of the answer flow that do not need a database: the flag, a missing model, empty retrieval, failures. */
class AnswerServiceTest {

    private final SearchService search = mock(SearchService.class);
    private final JdbcClient jdbc = mock(JdbcClient.class);
    private final AnswerCache cache = mock(AnswerCache.class);
    private final FakeAnswerLlm llm = new FakeAnswerLlm();
    @SuppressWarnings("unchecked")
    private final ObjectProvider<AnswerLlm> llmProvider = mock(ObjectProvider.class);

    @BeforeEach
    void wire() {
        when(llmProvider.getIfAvailable()).thenReturn(llm);
    }

    private AnswerService service(boolean enabled) {
        AnswerProperties props = new AnswerProperties(enabled, 6, 1200, Duration.ofMinutes(10), Duration.ofSeconds(8), false,
                List.of(), new AnswerProperties.RateLimit(10), new AnswerProperties.Breaker(10, 5, 50, Duration.ofSeconds(30)),
                new AnswerProperties.Llm("", "https://example.invalid", "m", ""));
        return new AnswerService(props, search, jdbc, llmProvider, cache, new SimpleMeterRegistry());
    }

    @Test
    void flagOffIsDisabledAndTouchesNothing() {
        AnswerResponse r = service(false).answer("how do I cache");
        assertThat(r.status()).isEqualTo(AnswerStatus.DISABLED);
        assertThat(r.answer()).isNull();
        assertThat(r.sources()).isEmpty();
        verifyNoInteractions(search, jdbc, cache);
        assertThat(llm.callCount()).isZero();
    }

    @Test
    void nothingRelevantIsNoAnswerWithoutCallingTheModel() {
        when(search.publicSemanticHits("q")).thenReturn(Optional.of(List.<SearchResult>of()));
        AnswerResponse r = service(true).answer("q");
        assertThat(r.status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(r.sources()).isEmpty();
        assertThat(llm.callCount()).isZero();
        verifyNoInteractions(jdbc);
    }

    @Test
    void noSemanticPathIsUnavailableAndDoesNotCallTheModel() {
        when(search.publicSemanticHits("q")).thenReturn(Optional.empty());
        assertThat(service(true).answer("q").status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).isZero();
    }

    @Test
    void aRetrievalFailureIsUnavailableNotAnError() {
        when(search.publicSemanticHits("q")).thenThrow(new IllegalStateException("qdrant down"));
        assertThat(service(true).answer("q").status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        assertThat(llm.callCount()).isZero();
    }

    @Test
    void noModelClientIsUnavailableBeforeAnyRetrieval() {
        when(llmProvider.getIfAvailable()).thenReturn(null);
        assertThat(service(true).answer("q").status()).isEqualTo(AnswerStatus.UNAVAILABLE);
        verifyNoInteractions(search, jdbc);
    }

    @Test
    void aCachedNoAnswerIsServedWithoutRetrievalOrTheModel() {
        when(cache.get("q", FakeAnswerLlm.MODEL)).thenReturn(Optional.of(new AnswerCache.Entry(AnswerResponse.noAnswer("m"), List.of())));
        AnswerResponse r = service(true).answer("q");
        assertThat(r.status()).isEqualTo(AnswerStatus.NO_ANSWER);
        assertThat(r.cached()).isTrue();
        verifyNoInteractions(search, jdbc);
        assertThat(llm.callCount()).isZero();
    }

    @Test
    void unavailableIsNeverCached() {
        when(search.publicSemanticHits("q")).thenReturn(Optional.empty());
        service(true).answer("q");
        org.mockito.Mockito.verify(cache, org.mockito.Mockito.never()).put(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void noAnswerFromEmptyRetrievalIsCached() {
        when(search.publicSemanticHits("q")).thenReturn(Optional.of(List.<SearchResult>of()));
        service(true).answer("q");
        org.mockito.Mockito.verify(cache).put(org.mockito.ArgumentMatchers.eq("q"), org.mockito.ArgumentMatchers.eq(FakeAnswerLlm.MODEL),
                org.mockito.ArgumentMatchers.any());
    }
}
