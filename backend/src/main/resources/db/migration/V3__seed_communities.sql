-- Communities are seeded; there is no create-community UI (plan section 3).
-- UTC_TIMESTAMP(3), not NOW(3), so the stored value is UTC whatever the server time zone is.
INSERT INTO communities (slug, name, description, created_at) VALUES
    ('java',        'Java',        'Language, JVM, tooling and libraries.',                UTC_TIMESTAMP(3)),
    ('spring-boot', 'Spring Boot', 'Spring Boot, Spring Data, Spring Security and friends.', UTC_TIMESTAMP(3)),
    ('databases',   'Databases',   'MySQL, indexing, transactions, caching and search.',   UTC_TIMESTAMP(3)),
    ('messaging',   'Messaging',   'Kafka, Redpanda, outbox patterns and event-driven design.', UTC_TIMESTAMP(3)),
    ('ai-search',   'AI & Search', 'Embeddings, vector stores and semantic search.',       UTC_TIMESTAMP(3));
