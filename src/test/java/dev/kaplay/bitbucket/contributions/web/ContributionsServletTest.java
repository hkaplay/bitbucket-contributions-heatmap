package dev.kaplay.bitbucket.contributions.web;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContributionsServletTest {

    @Test
    void englishForEveryBrowserLanguage() {
        for (Locale locale : new Locale[]{Locale.US, Locale.GERMANY, Locale.of("tr", "TR"), Locale.ROOT}) {
            assertEquals("en", ContributionsServlet.text(locale).get("contributions.locale"));
        }
    }
}
