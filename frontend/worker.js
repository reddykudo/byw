// Only these public Contributor routes may cross the private service binding.
const routes = new Map([
  ["/session", "GET"],
  ["/csrf", "GET"],
  ["/login", "POST"],
  ["/logout", "POST"],
  ["/me", "GET"],
  ["/me/profile", "PATCH"],
  ["/me/password", "PUT"],
  ["/me/payment-accounts", "GET, POST"],
  ["/me/dashboard", "GET"],
  ["/me/transactions", "GET"],
]);

function allowedMethods(path) {
  if (/^\/api\/v1\/public\/contributors\/[a-z0-9]{7,20}$/.test(path)) return "GET";
  const prefix = "/api/v1/contributors";
  if (!path.startsWith(prefix + "/")) return undefined;
  const action = path.slice(prefix.length);
  if (/^\/me\/transactions\/[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i.test(action)) return "GET";
  return routes.get(action);
}

function error(status, code, message, requestId, extra = {}) {
  return Response.json({
    success: false, code, message, data: null, errors: [{ field: null, code, message }],
    requestId, timestamp: new Date().toISOString(),
  }, {
    status,
    headers: { "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff", "X-Request-ID": requestId, ...extra },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (!/^\/(api|internal|actuator)(\/|$)/.test(url.pathname)) return env.ASSETS.fetch(request);

    const requestId = crypto.randomUUID();
    const allowed = allowedMethods(url.pathname);
    if (!allowed) return error(404, "NOT_FOUND", "Route not found.", requestId);
    if (!allowed.split(", ").includes(request.method)) {
      return error(405, "METHOD_NOT_ALLOWED", "Method not allowed.", requestId, { Allow: allowed });
    }
    const origin = request.headers.get("Origin");
    if (request.method !== "GET" && origin && origin !== url.origin) {
      return error(403, "FORBIDDEN", "Cross-origin request denied.", requestId);
    }

    // Never relay client-supplied internal credentials, forwarding headers or request IDs.
    const headers = new Headers({ Accept: "application/json", "X-Request-ID": requestId });
    for (const name of ["Content-Type", "X-CSRF-TOKEN"]) {
      if (request.headers.has(name)) headers.set(name, request.headers.get(name));
    }
    const session = request.headers.get("Cookie")?.split(";").map(part => part.trim())
      .find(part => part.startsWith("SESSION="));
    if (session && !url.pathname.startsWith("/api/v1/public/")) headers.set("Cookie", session);

    try {
      const target = "http://127.0.0.1:8081" + url.pathname + url.search;
      const upstream = await env.CONTRIBUTOR.fetch(new Request(target, {
        method: request.method, headers, body: request.body, duplex: "half", redirect: "manual",
      }));
      if (upstream.status >= 300 && upstream.status < 400 ||
          !/^application\/json(?:;|$)/i.test(upstream.headers.get("Content-Type") || "")) {
        return error(502, "INVALID_UPSTREAM_RESPONSE", "Contributor service unavailable.", requestId);
      }
      const response = new Response(upstream.body, upstream);
      response.headers.set("Cache-Control", "no-store");
      response.headers.set("X-Content-Type-Options", "nosniff");
      return response;
    } catch {
      console.error(JSON.stringify({ operation: "contributorProxy", requestId, status: 503 }));
      return error(503, "SERVICE_UNAVAILABLE", "Contributor service unavailable.", requestId);
    }
  },
};
