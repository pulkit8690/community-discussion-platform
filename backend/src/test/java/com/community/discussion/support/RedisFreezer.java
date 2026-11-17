package com.community.discussion.support;

import org.testcontainers.containers.GenericContainer;

/**
 * Takes Redis away without losing its mapped port: {@code docker pause} freezes the process, so connections stay
 * open but nothing answers. That is the hard case for a client (commands hang until their timeout), harder than a
 * refused connection. A real {@code stop} would hand the container a new port on restart and break the shared
 * Spring context, so tests freeze and thaw instead.
 */
public final class RedisFreezer {

    private final GenericContainer<?> redis;

    public RedisFreezer(GenericContainer<?> redis) {
        this.redis = redis;
    }

    public void freeze() {
        redis.getDockerClient().pauseContainerCmd(redis.getContainerId()).exec();
    }

    public void thaw() {
        redis.getDockerClient().unpauseContainerCmd(redis.getContainerId()).exec();
    }
}
