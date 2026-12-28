package dev.kaplay.bitbucket.contributions.util;

import com.atlassian.bitbucket.user.ApplicationUser;
import com.atlassian.bitbucket.user.Person;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IdentityResolverTest {

    private final AtomicInteger lookups = new AtomicInteger();
    private final IdentityResolver resolver = new IdentityResolver(email -> {
        lookups.incrementAndGet();
        return Map.of("info@example.com", 7).get(email);
    });

    @Test
    void bitbucketsOwnLinkWinsOverEmail() {
        ApplicationUser user = mock(ApplicationUser.class);
        when(user.getId()).thenReturn(3);
        when(user.getEmailAddress()).thenReturn("info@example.com");
        assertEquals(3, resolver.resolve(user));
        assertEquals(0, lookups.get());
    }

    @Test
    void emailIsCaseInsensitiveEvenInTurkishLocale() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            assertEquals(7, resolver.resolve(person("INFO@Example.com")));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void unknownAuthorsAreRememberedAsUnknown() {
        assertNull(resolver.resolve(person("x@example.com")));
        assertNull(resolver.resolve(person("x@example.com")));
        assertEquals(1, lookups.get());
        assertNull(resolver.resolve(person("  ")));
        assertNull(resolver.resolve(person(null)));
        assertNull(resolver.resolve(null));
    }

    private static Person person(String email) {
        Person person = mock(Person.class);
        when(person.getEmailAddress()).thenReturn(email);
        return person;
    }
}
