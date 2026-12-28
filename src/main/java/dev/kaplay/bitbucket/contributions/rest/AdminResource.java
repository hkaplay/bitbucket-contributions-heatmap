package dev.kaplay.bitbucket.contributions.rest;

import com.atlassian.annotations.security.SystemAdminOnly;
import com.atlassian.bitbucket.repository.Repository;
import dev.kaplay.bitbucket.contributions.admin.ContributionSettings;
import dev.kaplay.bitbucket.contributions.index.ContributionStore;
import dev.kaplay.bitbucket.contributions.index.IndexJobs;
import dev.kaplay.bitbucket.contributions.model.ContribRepoState;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static dev.kaplay.bitbucket.contributions.rest.Responses.error;

@Path("/admin")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@SystemAdminOnly
public class AdminResource {

    private final IndexJobs jobs;
    private final ContributionSettings settings;
    private final ContributionStore store;

    @Inject
    public AdminResource(IndexJobs jobs, ContributionSettings settings, ContributionStore store) {
        this.jobs = jobs;
        this.settings = settings;
        this.store = store;
    }

    public record RepoStatus(String project, String repo, Long lastIndexedAt, boolean backfillDone, String lastError) {
    }

    public record Status(boolean running, int total, int done, int failed, List<RepoStatus> repositories) {
    }

    public record SettingsRequest(String timezone, List<String> excluded, Integer parallelism, Integer batchSize) {
    }

    @GET
    @Path("/status")
    public Response status() {
        Map<Integer, ContribRepoState> states = store.repoStates().stream()
                .collect(Collectors.toMap(ContribRepoState::getRepositoryId, Function.identity()));
        List<RepoStatus> repositories = jobs.repositories().stream()
                .map(repository -> status(repository, states.get(repository.getId()))).toList();
        return Responses.ok(new Status(jobs.isRunning(), repositories.size(),
                (int) repositories.stream().filter(RepoStatus::backfillDone).count(),
                (int) repositories.stream().filter(r -> r.lastError() != null).count(),
                repositories));
    }

    /**
     * The REST v2 XSRF filter does not check a POST without a body. Another site cannot send
     * this custom header without a CORS preflight, so it is required explicitly here.
     */
    @POST
    @Path("/reindex")
    public Response reindex(@HeaderParam("X-Atlassian-Token") String xsrfToken) {
        if (!"no-check".equals(xsrfToken)) {
            return error(Response.Status.FORBIDDEN, "XSRF check failed: send X-Atlassian-Token: no-check");
        }
        return jobs.reindex() ? Response.accepted(Map.of("started", true)).build()
                : error(Response.Status.CONFLICT, "already running");
    }

    @GET
    @Path("/settings")
    public Response getSettings() {
        return Responses.ok(settings.get());
    }

    @PUT
    @Path("/settings")
    public Response updateSettings(SettingsRequest request) {
        ContributionSettings.Values current = settings.get();
        ContributionSettings.Values updated;
        try {
            updated = new ContributionSettings.Values(request.timezone(), request.excluded(),
                    request.parallelism() == null ? current.parallelism() : request.parallelism(),
                    request.batchSize() == null ? current.batchSize() : request.batchSize());
        } catch (IllegalArgumentException e) {
            return error(Response.Status.BAD_REQUEST, e.getMessage());
        }
        boolean timezoneChanged = !updated.zone().equals(current.zone());
        if (timezoneChanged && jobs.isRunning()) {
            return error(Response.Status.CONFLICT, "indexing is running; change the timezone when it finishes");
        }
        settings.save(updated);
        if (timezoneChanged) {
            jobs.timezoneChanged();
        }
        return Responses.ok(updated);
    }

    private static RepoStatus status(Repository repository, ContribRepoState state) {
        return new RepoStatus(repository.getProject().getKey(), repository.getSlug(),
                state == null ? null : state.getLastIndexedAt(),
                state != null && state.isBackfillDone(),
                state == null ? null : state.getLastError());
    }
}
