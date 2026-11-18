package com.community.discussion.comment;

import com.community.discussion.common.BadInputException;

import java.util.Arrays;
import java.util.Locale;

/**
 * How the comments of a thread are ordered, at BOTH levels (top-level comments and each comment's replies); ties are always
 * created_at ASC, then id ASC. The 200 top-level cap applies after sorting.
 *
 * <ul>
 *   <li><b>best</b> (default): the lower bound of the Wilson score interval at z = 1.96 from the up and down counts, 0 when there are no votes.
 *       It prefers 40 up / 2 down over 2 up / 0 down, because it accounts for how much evidence there is.</li>
 *   <li><b>top</b>: score DESC.</li>
 *   <li><b>new</b>: created_at DESC.</li>
 * </ul>
 * The expression is computed in DOUBLE arithmetic (the {@code 1.0e0} factors), because MySQL divides integers into a DECIMAL
 * with only a few digits of scale, which would make nearby values tie.
 */
public enum CommentSort {
    BEST("CASE WHEN {t}.upvotes + {t}.downvotes = 0 THEN 0 ELSE "
            + "(({t}.upvotes * 1.0e0 / ({t}.upvotes + {t}.downvotes)) + 3.8416e0 / (2 * ({t}.upvotes + {t}.downvotes)) "
            + "- 1.96e0 * SQRT((({t}.upvotes * 1.0e0 / ({t}.upvotes + {t}.downvotes)) * (1 - {t}.upvotes * 1.0e0 / ({t}.upvotes + {t}.downvotes)) "
            + "+ 3.8416e0 / (4 * ({t}.upvotes + {t}.downvotes))) / ({t}.upvotes + {t}.downvotes))) "
            + "/ (1 + 3.8416e0 / ({t}.upvotes + {t}.downvotes)) END"),
    TOP("{t}.score"),
    NEW("{t}.created_at");

    private final String template;

    CommentSort(String template) {
        this.template = template;
    }

    /** The sort key for the comments table under the given alias (higher first). */
    public String key(String alias) {
        return template.replace("{t}", alias);
    }

    public static CommentSort parse(String value) {
        return Arrays.stream(values()).filter(s -> s.name().equals(value.toUpperCase(Locale.ROOT))).findFirst()
                .orElseThrow(() -> new BadInputException("commentSort", "must be one of best, top, new"));
    }
}
