package com.community.discussion.library;

import com.community.discussion.auth.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Save and hide (idempotent 204s), my saved list, and the per-post state the feed merges in. All need a token. */
@RestController
public class LibraryController {

    private final LibraryService library;

    public LibraryController(LibraryService library) {
        this.library = library;
    }

    @PutMapping("/api/posts/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void savePost(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.save(LibraryService.Kind.POST, id, CurrentUser.id(jwt));
    }

    @DeleteMapping("/api/posts/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsavePost(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.unsave(LibraryService.Kind.POST, id, CurrentUser.id(jwt));
    }

    @PutMapping("/api/comments/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveComment(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.save(LibraryService.Kind.COMMENT, id, CurrentUser.id(jwt));
    }

    @DeleteMapping("/api/comments/{id}/save")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsaveComment(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.unsave(LibraryService.Kind.COMMENT, id, CurrentUser.id(jwt));
    }

    @PutMapping("/api/posts/{id}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.hide(id, CurrentUser.id(jwt));
    }

    @DeleteMapping("/api/posts/{id}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unhide(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
        library.unhide(id, CurrentUser.id(jwt));
    }

    @GetMapping("/api/me/saved")
    public LibraryService.SavedPage saved(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return library.saved(CurrentUser.id(jwt), page, size);
    }

    /** {@code ?ids=1,2,3} (1 to 50 ids): an object keyed by post id with {myVote, saved, hidden}; inaccessible ids are left out. */
    @GetMapping("/api/me/post-states")
    public Map<Long, LibraryService.PostState> postStates(@AuthenticationPrincipal Jwt jwt, @RequestParam(name = "ids", required = false) List<Long> ids) {
        return library.postStates(CurrentUser.id(jwt), ids == null ? List.of() : ids);
    }
}
