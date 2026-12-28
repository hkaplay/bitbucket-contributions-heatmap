package dev.kaplay.bitbucket.contributions.util;

import com.atlassian.bitbucket.user.ApplicationUser;
import com.atlassian.bitbucket.user.Person;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Matches a commit author to a user: Bitbucket's own link first, then email/alias.
 * Used for a single indexing run and remembers email lookups for that run. Not thread-safe.
 */
public final class IdentityResolver {

    private final Function<String, Integer> userIdByEmail;
    private final Map<String, Optional<Integer>> cache = new HashMap<>();

    /** @param userIdByEmail maps a lowercase email to a user id, or returns null if there is no match */
    public IdentityResolver(Function<String, Integer> userIdByEmail) {
        this.userIdByEmail = userIdByEmail;
    }

    public Integer resolve(Person author) {
        if (author instanceof ApplicationUser user) {
            return user.getId();
        }
        return author == null ? null : resolveEmail(author.getEmailAddress());
    }

    public Integer resolveEmail(String email) {
        String key = normalizeEmail(email);
        if (key == null) {
            return null;
        }
        return cache.computeIfAbsent(key, k -> Optional.ofNullable(userIdByEmail.apply(k))).orElse(null);
    }

    /** Locale.ROOT is required: in a Turkish locale "I" becomes a dotless i and matching breaks. */
    public static String normalizeEmail(String email) {
        return email == null || email.isBlank() ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
