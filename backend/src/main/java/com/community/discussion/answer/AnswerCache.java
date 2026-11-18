package com.community.discussion.answer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Caches finished answers by normalised query for {@code answer.cache-ttl}. Safe to share between users because an answer
 * is built only from the anonymous reader's view. Redis is only a cache: nothing here throws; a Redis or JSON failure is a
 * miss (and a failed write is just logged). Each entry also keeps the ids of every post that was sent to the model, so the
 * service can re-check them before serving a hit.
 */
@Component
public class AnswerCache {

    private static final Logger log = LoggerFactory.getLogger(AnswerCache.class);

    /** The response plus every post id that went into the prompt (cited or not). */
    public record Entry(AnswerResponse response, List<Long> sentPostIds) {
    }

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final AnswerProperties properties;

    public AnswerCache(StringRedisTemplate redis, JsonMapper json, AnswerProperties properties) {
        this.redis = redis;
        this.json = json;
        this.properties = properties;
    }

    /** {@code answer:<prompt version>:<sha-256 of the normalised query and the model>}. */
    static String key(String query, String model) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((QueryNormalizer.normalize(query) + "\n" + model).getBytes(StandardCharsets.UTF_8));
            return "answer:" + AnswerPrompt.VERSION + ":" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 is always present
        }
    }

    public Optional<Entry> get(String query, String model) {
        String key = key(query, model);
        try {
            String raw = redis.opsForValue().get(key);
            return raw == null ? Optional.empty() : Optional.of(json.readValue(raw, Entry.class));
        } catch (RuntimeException e) {
            log.warn("answer cache read failed, computing the answer: {}", e.toString());
            return Optional.empty();
        }
    }

    public void put(String query, String model, Entry entry) {
        put(query, model, entry, properties.cacheTtl());
    }

    /** Same, with a TTL of its own (a shaky outcome, such as a reply that stayed uncited after the retry, is kept only briefly). */
    public void put(String query, String model, Entry entry, java.time.Duration ttl) {
        try {
            redis.opsForValue().set(key(query, model), json.writeValueAsString(entry), ttl);
        } catch (RuntimeException e) {
            log.warn("answer cache write failed, the answer was served anyway: {}", e.toString());
        }
    }

    public void evict(String query, String model) {
        try {
            redis.delete(key(query, model));
        } catch (RuntimeException e) {
            log.warn("answer cache delete failed, the entry will expire by TTL: {}", e.toString());
        }
    }
}
