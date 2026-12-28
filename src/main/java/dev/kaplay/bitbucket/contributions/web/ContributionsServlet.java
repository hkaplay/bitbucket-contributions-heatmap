package dev.kaplay.bitbucket.contributions.web;

import com.atlassian.annotations.security.LicensedOnly;
import com.atlassian.bitbucket.auth.AuthenticationContext;
import com.atlassian.bitbucket.nav.NavBuilder;
import com.atlassian.bitbucket.permission.Permission;
import com.atlassian.bitbucket.permission.PermissionValidationService;
import com.atlassian.bitbucket.user.ApplicationUser;
import com.atlassian.bitbucket.user.UserService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.soy.renderer.SoyTemplateRenderer;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Renders the skeleton of the three pages; the data comes from REST: /users/{slug}, /account, /admin. */
@LicensedOnly
public class ContributionsServlet extends HttpServlet {

    private static final String TEMPLATES = "dev.kaplay.bitbucket.bitbucket-contributions:server-soy";

    private final AuthenticationContext authenticationContext;
    private final NavBuilder navBuilder;
    private final PermissionValidationService permissionValidationService;
    private final SoyTemplateRenderer soyTemplateRenderer;
    private final UserService userService;

    @Inject
    public ContributionsServlet(@ComponentImport AuthenticationContext authenticationContext,
                                @ComponentImport NavBuilder navBuilder,
                                @ComponentImport PermissionValidationService permissionValidationService,
                                @ComponentImport SoyTemplateRenderer soyTemplateRenderer,
                                @ComponentImport UserService userService) {
        this.authenticationContext = authenticationContext;
        this.navBuilder = navBuilder;
        this.permissionValidationService = permissionValidationService;
        this.soyTemplateRenderer = soyTemplateRenderer;
        this.userService = userService;
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ApplicationUser viewer = authenticationContext.getCurrentUser();
        if (viewer == null) {
            response.sendRedirect(navBuilder.login().next(request.getRequestURI().substring(request.getContextPath().length())).buildAbsolute());
            return;
        }
        Map<String, String> text = text(request.getLocale());
        String path = request.getPathInfo() == null ? "" : request.getPathInfo();
        if (path.startsWith("/users/")) {
            ApplicationUser user = userService.getUserBySlug(path.substring("/users/".length()));
            if (user != null) {
                render(response, "profile", Map.of("user", user, "text", text));
                return;
            }
        } else if (path.equals("/account")) {
            render(response, "account", Map.of("user", viewer, "text", text));
            return;
        } else if (path.equals("/admin")) {
            permissionValidationService.validateForGlobal(Permission.SYS_ADMIN);
            render(response, "admin", Map.of("text", text, "systemTimezone", ZoneId.systemDefault().getId()));
            return;
        }
        response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    /**
     * English unless a contributions_xx.properties file exists for the browser's language. Bitbucket's own i18n
     * service cannot be used here: it ignores such a file unless the matching language pack is installed.
     */
    static Map<String, String> text(Locale locale) {
        ResourceBundle bundle = ResourceBundle.getBundle("i18n.contributions", Locale.of(locale.getLanguage()),
                ContributionsServlet.class.getClassLoader(),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        return bundle.keySet().stream().collect(Collectors.toMap(Function.identity(), bundle::getString));
    }

    private void render(HttpServletResponse response, String template, Map<String, Object> data) throws IOException {
        response.setContentType("text/html;charset=UTF-8");
        soyTemplateRenderer.render(response.getWriter(), TEMPLATES, "contributions.page." + template, data);
    }
}
