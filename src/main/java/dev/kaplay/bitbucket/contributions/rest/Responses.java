package dev.kaplay.bitbucket.contributions.rest;

import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;

import java.util.Map;

final class Responses {

    private Responses() {
    }

    /** The response depends on the viewer's permissions; no intermediary may store it. */
    static Response ok(Object body) {
        CacheControl noStore = new CacheControl();
        noStore.setNoStore(true);
        return Response.ok(body).cacheControl(noStore).build();
    }

    static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("error", message)).build();
    }
}
