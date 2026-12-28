package dev.kaplay.bitbucket.contributions.rest;

import com.atlassian.annotations.security.LicensedOnly;
import com.atlassian.bitbucket.auth.AuthenticationContext;
import com.atlassian.bitbucket.permission.Permission;
import com.atlassian.bitbucket.permission.PermissionService;
import com.atlassian.bitbucket.user.ApplicationUser;
import com.atlassian.bitbucket.user.UserService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import dev.kaplay.bitbucket.contributions.index.ContributionStore;
import dev.kaplay.bitbucket.contributions.query.ContributionQuery;
import dev.kaplay.bitbucket.contributions.util.DateRange;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

import static dev.kaplay.bitbucket.contributions.rest.Responses.error;

@Path("/users/{userSlug}")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@LicensedOnly
public class UserResource {

    private static final Pattern EMAIL = Pattern.compile("[^\\s@]{1,64}@[^\\s@]{1,190}");
    private static final int MAX_ALIASES = 20;

    private final AuthenticationContext authenticationContext;
    private final PermissionService permissionService;
    private final ContributionQuery query;
    private final ContributionStore store;
    private final UserService userService;

    @Inject
    public UserResource(@ComponentImport AuthenticationContext authenticationContext,
                        @ComponentImport PermissionService permissionService,
                        ContributionQuery query,
                        ContributionStore store,
                        @ComponentImport UserService userService) {
        this.authenticationContext = authenticationContext;
        this.permissionService = permissionService;
        this.query = query;
        this.store = store;
        this.userService = userService;
    }

    public record AliasRequest(String email) {
    }

    @GET
    @Path("/calendar")
    public Response calendar(@PathParam("userSlug") String userSlug, @QueryParam("from") String from, @QueryParam("to") String to) {
        return read(userSlug, user -> query.calendar(user.getId(), DateRange.parse(from, to, query.today())));
    }

    @GET
    @Path("/repos")
    public Response repositories(@PathParam("userSlug") String userSlug, @QueryParam("from") String from, @QueryParam("to") String to) {
        return read(userSlug, user -> query.repositories(user.getId(), DateRange.parse(from, to, query.today())));
    }

    @GET
    @Path("/day/{date}")
    public Response day(@PathParam("userSlug") String userSlug, @PathParam("date") String date) {
        return read(userSlug, user -> query.day(user.getId(), DateRange.day(date)));
    }

    @GET
    @Path("/aliases")
    public Response aliases(@PathParam("userSlug") String userSlug) {
        return manage(userSlug, user -> aliasList(user));
    }

    @POST
    @Path("/aliases")
    public Response addAlias(@PathParam("userSlug") String userSlug, AliasRequest request) {
        return manage(userSlug, user -> {
            String email = request == null || request.email() == null ? "" : request.email().trim();
            if (!EMAIL.matcher(email).matches()) {
                return error(Response.Status.BAD_REQUEST, "invalid email");
            }
            if (store.aliases(user.getId()).size() >= MAX_ALIASES) {
                return error(Response.Status.BAD_REQUEST, "at most " + MAX_ALIASES + " aliases");
            }
            return store.addAlias(user.getId(), email) ? aliasList(user)
                    : error(Response.Status.CONFLICT, "email belongs to another user");
        });
    }

    @DELETE
    @Path("/aliases")
    public Response removeAlias(@PathParam("userSlug") String userSlug, @QueryParam("email") String email) {
        return manage(userSlug, user -> {
            if (email == null || email.isBlank()) {
                return error(Response.Status.BAD_REQUEST, "invalid email");
            }
            store.removeAlias(user.getId(), email);
            return aliasList(user);
        });
    }

    private Response aliasList(ApplicationUser user) {
        List<String> aliases = store.aliases(user.getId());
        return Responses.ok(aliases);
    }

    private Response read(String userSlug, Function<ApplicationUser, Object> work) {
        ApplicationUser user = userService.getUserBySlug(userSlug);
        if (user == null) {
            return error(Response.Status.NOT_FOUND, "user not found");
        }
        try {
            return Responses.ok(work.apply(user));
        } catch (IllegalArgumentException e) {
            return error(Response.Status.BAD_REQUEST, e.getMessage());
        }
    }

    /** Only the account owner or an administrator can see and change aliases. */
    private Response manage(String userSlug, Function<ApplicationUser, Response> work) {
        ApplicationUser user = userService.getUserBySlug(userSlug);
        ApplicationUser caller = authenticationContext.getCurrentUser();
        boolean self = user != null && caller != null && user.getId() == caller.getId();
        if (!self && !permissionService.hasGlobalPermission(Permission.ADMIN)) {
            return error(Response.Status.FORBIDDEN, "not allowed");
        }
        return user == null ? error(Response.Status.NOT_FOUND, "user not found") : work.apply(user);
    }
}
