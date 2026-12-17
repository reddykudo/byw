import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

const origin = "https://byw.bharath-kudo.workers.dev";
const call = (path, env, init) => worker.fetch(new Request(origin + path, init), env);

test("SPA navigation uses the static assets binding", async () => {
  const response = await call("/c/dummyuser", { ASSETS: { fetch: () => new Response("React") } });
  assert.equal(await response.text(), "React");
});

test("private and unbound routes cannot reach either binding", async () => {
  for (const path of ["/internal/v1/contributors/eligibility", "/actuator/health", "/api/v1/orders/admin",
    "/internal/v1/orders/payment-events", "/api/v1/orders/123/retry",
    "/api/v1/contributors/me%2f..%2finternal", "/api/v1/contributors/admin"]) {
    assert.equal((await call(path, {})).status, 404);
  }
  assert.equal((await call("/api/v1/contributors/login", {})).status, 405);
  assert.equal((await call("/api/v1/contributors/logout", {}, {
    method: "POST", headers: { Origin: "https://example.org" },
  })).status, 403);
});

test("login forwards only session and CSRF, and preserves rotated cookies", async () => {
  let sent;
  const cookie = "SESSION=rotated; Path=/; HttpOnly; Secure; SameSite=Lax";
  const response = await call("/api/v1/contributors/login", { CONTRIBUTOR: { fetch(request) {
    sent = request;
    return Response.json({ success: true }, { headers: { "Set-Cookie": cookie } });
  } } }, {
    method: "POST", body: "{}", headers: {
      Origin: origin, Cookie: "other=x; SESSION=first", "X-CSRF-TOKEN": "token", "Content-Type": "application/json",
      "X-Internal-API-Key": "fake", "X-Request-ID": "fake", "X-Forwarded-For": "fake",
    },
  });
  assert.equal(sent.url, "http://127.0.0.1:8081/api/v1/contributors/login");
  assert.equal(sent.headers.get("Cookie"), "SESSION=first");
  assert.equal(sent.headers.get("X-CSRF-TOKEN"), "token");
  assert.equal(sent.headers.get("X-Internal-API-Key"), null);
  assert.equal(sent.headers.get("X-Forwarded-For"), null);
  assert.notEqual(sent.headers.get("X-Request-ID"), "fake");
  assert.equal(await sent.text(), "{}");
  assert.equal(response.headers.get("Set-Cookie"), cookie);
  assert.equal(response.headers.get("Cache-Control"), "no-store");
});

test("public profile omits session and rejects HTML fallback", async () => {
  let sent;
  const response = await call("/api/v1/public/contributors/dummyuser", {
    CONTRIBUTOR: { fetch(request) { sent = request; return new Response("<html>"); } },
  }, { headers: { Cookie: "SESSION=secret" } });
  assert.equal(sent.headers.get("Cookie"), null);
  assert.equal(response.status, 502);
  assert.equal((await response.json()).success, false);
});

const orderId = "550e8400-e29b-41d4-a716-446655440002";
for (const [method, path, needsKey] of [
  ["GET", "/api/v1/appreciation-items", false],
  ["POST", "/api/v1/orders/price-preview", false],
  ["POST", "/api/v1/orders", true],
  ["GET", "/api/v1/orders/" + orderId, false],
  ["POST", "/api/v1/orders/" + orderId + "/retry", true],
]) {
  test(method + " " + path + " uses only the Order binding", async () => {
    const key = crypto.randomUUID();
    let sent;
    const env = { ORDER: { fetch(request) {
      sent = request;
      return Response.json({ success: true }, { headers: { "Set-Cookie": "SESSION=unexpected" } });
    } } };
    const body = method === "POST" && !path.endsWith("/retry") ? '{"test":true}' : undefined;
    const response = await worker.fetch(new Request("https://ayw.arsr.shop" + path, {
      method, body, headers: {
        Origin: "https://ayw.arsr.shop", "Content-Type": "application/json", "Idempotency-Key": key,
        Cookie: "SESSION=secret", "X-CSRF-TOKEN": "secret", "X-Internal-API-Key": "secret",
        Authorization: "secret", "X-Forwarded-For": "spoofed",
      },
    }), env);
    assert.equal(response.status, 200);
    assert.equal(sent.url, "http://127.0.0.1:8082" + path);
    assert.equal(sent.method, method);
    assert.equal(await sent.text(), body ?? "");
    assert.equal(sent.headers.get("Idempotency-Key"), needsKey ? key : null);
    for (const name of ["Cookie", "Authorization", "X-Internal-API-Key", "X-CSRF-TOKEN", "X-Forwarded-For"]) {
      assert.equal(sent.headers.has(name), false);
    }
    assert.equal(response.headers.has("Set-Cookie"), false);
    assert.equal(response.headers.get("Cache-Control"), "no-store");
  });
}

test("Order fails closed on missing binding, invalid methods and foreign origins", async () => {
  assert.equal((await call("/api/v1/appreciation-items", {})).status, 503);
  assert.equal((await call("/api/v1/orders", {})).status, 405);
  assert.equal((await call("/api/v1/orders", {}, {
    method: "POST", headers: { Origin: "https://example.org" },
  })).status, 403);
});

test("payment routes preserve signed bytes and isolate cookies and credentials", async () => {
  for (const path of ["/api/v1/webhooks/razorpay", "/api/v1/payments/verify"]) {
    const webhook = path.includes("webhooks");
    const raw = '{ "fixture": 1 }';
    const response = await call(path, { PAYMENT: { async fetch(request) {
      assert.equal(request.url, "http://127.0.0.1:8083" + path);
      assert.equal(await request.text(), raw);
      assert.equal(request.headers.get("Cookie"), null);
      assert.equal(request.headers.get("X-Internal-API-Key"), null);
      assert.equal(request.headers.get("X-Razorpay-Signature"), webhook ? "signed" : null);
      assert.equal(request.headers.get("X-Razorpay-Event-Id"), webhook ? "event" : null);
      return webhook ? new Response(null) : Response.json({ success: true });
    } } }, { method: "POST", headers: { Cookie: "SESSION=test", "X-Internal-API-Key": "never",
      "X-Razorpay-Signature": "signed", "X-Razorpay-Event-Id": "event" }, body: raw });
    assert.equal(response.status, 200);
  }
});
