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
  for (const path of ["/internal/v1/contributors/eligibility", "/actuator/health", "/api/v1/orders",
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
