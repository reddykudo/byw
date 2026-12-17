// Only explicitly listed routes may cross either private service binding.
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

function contributorMethods(path) {
  if (/^\/api\/v1\/public\/contributors\/[a-z0-9]{7,20}$/.test(path)) return "GET";
  const prefix = "/api/v1/contributors";
  if (!path.startsWith(prefix + "/")) return undefined;
  const action = path.slice(prefix.length);
  if (/^\/me\/transactions\/[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i.test(action)) return "GET";
  return routes.get(action);
}

function orderMethods(path) {
  if (path === "/api/v1/appreciation-items") return "GET";
  if (path === "/api/v1/orders" || path === "/api/v1/orders/price-preview") return "POST";
  const match = /^\/api\/v1\/orders\/[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-4[a-fA-F0-9]{3}-[89abAB][a-fA-F0-9]{3}-[a-fA-F0-9]{12}(\/retry)?$/.exec(path);
  if (match) return match[1] ? "POST" : "GET";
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
    const order = orderMethods(url.pathname);
    const webhook = url.pathname === "/api/v1/webhooks/razorpay";
    const payment = webhook || url.pathname === "/api/v1/payments/verify";
    const allowed = payment ? "POST" : order ?? contributorMethods(url.pathname);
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
    if (request.headers.has("Content-Type")) headers.set("Content-Type", request.headers.get("Content-Type"));
    if (webhook) {
      for (const name of ["X-Razorpay-Signature", "X-Razorpay-Event-Id"]) {
        if (request.headers.has(name)) headers.set(name, request.headers.get(name));
      }
    } else if (order) {
      const key = request.headers.get("Idempotency-Key");
      if (key && (url.pathname === "/api/v1/orders" || url.pathname.endsWith("/retry"))) {
        headers.set("Idempotency-Key", key);
      }
    } else if (!payment && !url.pathname.startsWith("/api/v1/public/")) {
      const token = request.headers.get("X-CSRF-TOKEN");
      if (token) headers.set("X-CSRF-TOKEN", token);
      const session = request.headers.get("Cookie")?.split(";").map(part => part.trim())
        .find(part => part.startsWith("SESSION="));
      if (session) headers.set("Cookie", session);
    }

    const service = payment ? "Payment" : order ? "Order" : "Contributor";
    const binding = payment ? env.PAYMENT : order ? env.ORDER : env.CONTRIBUTOR;
    if (!binding) return error(503, "SERVICE_UNAVAILABLE", service + " service unavailable.", requestId);
    try {
      const base = payment ? "http://127.0.0.1:8083" : order ? "http://127.0.0.1:8082" : "http://127.0.0.1:8081";
      const upstream = await binding.fetch(new Request(base + url.pathname + url.search, {
        method: request.method, headers, body: request.body, duplex: "half", redirect: "manual",
      }));
      if (upstream.status >= 300 && upstream.status < 400 ||
          !(webhook && upstream.status === 200) && !/^application\/json(?:;|$)/i.test(upstream.headers.get("Content-Type") || "")) {
        return error(502, "INVALID_UPSTREAM_RESPONSE", service + " service unavailable.", requestId);
      }
      const response = new Response(upstream.body, upstream);
      if (order || payment) response.headers.delete("Set-Cookie");
      response.headers.set("Cache-Control", "no-store");
      response.headers.set("X-Content-Type-Options", "nosniff");
      return response;
    } catch {
      console.error(JSON.stringify({ operation: "serviceProxy", service, requestId, status: 503 }));
      return error(503, "SERVICE_UNAVAILABLE", service + " service unavailable.", requestId);
    }
  },
};
