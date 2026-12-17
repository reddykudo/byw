// Local test ingress. Never point a tunnel directly at Vite or the Payment JVM.
import { createServer } from "node:http";

const path = "/api/v1/webhooks/razorpay";
const limit = 256 * 1024;
const server = createServer(async (request, response) => {
  const finish = status => response.writeHead(status, { "Cache-Control": "no-store" }).end();
  if (request.method !== "POST" || request.url !== path) return finish(404);
  const signature = request.headers["x-razorpay-signature"];
  const eventId = request.headers["x-razorpay-event-id"];
  if (!/^[a-f0-9]{64}$/i.test(signature ?? "") ||
      (eventId !== undefined && !/^[A-Za-z0-9_-]{1,255}$/.test(eventId))) return finish(400);

  const chunks = [];
  let size = 0;
  try {
    for await (const chunk of request) {
      size += chunk.length;
      if (size > limit) return finish(413);
      chunks.push(chunk);
    }
    const headers = { "content-type": "application/json", "x-razorpay-signature": signature };
    if (eventId) headers["x-razorpay-event-id"] = eventId;
    const upstream = await fetch("http://127.0.0.1:8083" + path, {
      method: "POST", headers, body: Buffer.concat(chunks),
      redirect: "error", signal: AbortSignal.timeout(4500)
    });
    await upstream.body?.cancel();
    finish(upstream.status);
  } catch {
    finish(503);
  }
});
server.requestTimeout = 10000;
server.maxConnections = 32;
server.listen(58284, "127.0.0.1");
