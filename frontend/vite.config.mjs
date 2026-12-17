import { defineConfig } from "vite";
import { createReadStream } from "node:fs";
import { join } from "node:path";

function publicService(port) {
  return {
    target: 'http://127.0.0.1:' + port,
    configure(proxy) {
      proxy.on("proxyReq", request => {
        request.removeHeader("x-internal-api-key");
        request.removeHeader("x-request-id");
      });
    }
  };
}

const proxy = {
  "^/api/v1/(payments/verify|webhooks/razorpay)$": publicService(8083),
  "^/api/v1/(public/)?contributors(/|$)": publicService(8081),
  "^/api/v1/(appreciation-items|orders)(/|$)": publicService(8082)
};

// In local development, serve only the published WebP files from the sandbox image directory.
function servePictures(server) {
  const directory = process.env.CONTRIBUTOR_IMAGE_DIR;
  if (!directory) return;
  server.middlewares.use((request, response, next) => {
    const file = request.url.match(/^\/images\/contributors\/([a-f0-9-]{36}\.webp)$/);
    if (!file || request.method !== "GET") return next();
    const picture = createReadStream(join(directory, file[1]));
    picture.on("error", () => { response.statusCode = 404; response.end(); });
    response.setHeader("Content-Type", "image/webp");
    picture.pipe(response);
  });
}

export default defineConfig({
  server: { host: "127.0.0.1", proxy },
  preview: { host: "127.0.0.1", proxy },
  plugins: [{ name: "sandbox-pictures", configureServer: servePictures, configurePreviewServer: servePictures }]
});
