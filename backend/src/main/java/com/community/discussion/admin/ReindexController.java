package com.community.discussion.admin;

import com.community.discussion.common.ConflictException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator endpoint, guarded by {@link AdminKeyFilter} before it gets here (404 when no ADMIN_KEY is configured, 401 for
 * a wrong key). Synchronous: it returns when the whole collection has been rebuilt.
 */
@RestController
@RequestMapping("/api/admin")
public class ReindexController {

    private final ObjectProvider<ReindexService> reindex;

    public ReindexController(ObjectProvider<ReindexService> reindex) {
        this.reindex = reindex;
    }

    @PostMapping("/reindex")
    public ReindexService.Result reindex() {
        ReindexService service = reindex.getIfAvailable();
        if (service == null) {
            throw new ConflictException("Indexing is off", "Semantic indexing is disabled (search.indexing.enabled=false), so there is nothing to rebuild.");
        }
        return service.reindex();
    }
}
