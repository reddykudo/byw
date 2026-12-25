import http.client, http.server, os, re, socket, subprocess, tempfile, threading, time
from pathlib import Path

class Echo(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.headers = self.headers
        self.server.route = self.path
        self.send_response(200)
        self.end_headers()
    do_PATCH = do_GET
    do_POST = do_GET
    def log_message(self, *args):
        pass

with tempfile.TemporaryDirectory() as directory, http.server.HTTPServer(("127.0.0.1", 0), Echo) as backend:
    threading.Thread(target=backend.serve_forever, daemon=True).start()
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    root = Path(directory)
    config = Path("byw.conf").read_text().split("# Separate private")[0]
    config = re.sub(r"server 10[.][0-9.]+:808[123];", f"server 127.0.0.1:{backend.server_port};", config)
    for file in Path(".").glob("*.inc"):
        config = config.replace(f"include /etc/nginx/byw/{file.name};", file.read_text())
    config = config.replace("127.0.0.1:8180", f"127.0.0.1:{port}").replace("proxy_pass https:", "proxy_pass http:")
    config = re.sub(r"proxy_ssl_.*?;", "", config)
    dirs = " ".join(f"{name}_temp_path {directory}/{name};" for name in ["client_body","proxy","fastcgi","scgi","uwsgi"])
    (root/"nginx.conf").write_text(f"daemon off; pid {directory}/pid; events {{}} http {{ access_log off; {dirs} {config} }}")
    process = subprocess.Popen([os.getenv("NGINX_BIN","nginx"), "-p", directory, "-c", str(root/"nginx.conf"), "-e", "stderr"])
    def check(path, expected, method="GET", body="", ip="192.0.2.1", **extra):
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=3)
        headers = {"Host":"contributor.arsr.shop", "CF-Connecting-IP":ip, "X-Forwarded-For":"192.0.2.99",
                   "X-Internal-API-Key":"invalid", "Cookie":"private", "X-Request-ID":"untrusted", **extra}
        connection.request(method, path, body, headers)
        response = connection.getresponse()
        assert response.status == expected, (path,response.status,expected)
        response.read()
        connection.close()
    try:
        for attempt in range(100):
            try:
                socket.create_connection(("127.0.0.1", port), timeout=1).close()
                break
            except ConnectionRefusedError:
                assert process.poll() is None
                time.sleep(.02)
        for path in ["/internal/v1/payments/orders","/actuator/health","/api/v1/contributors/me/admin","/images/contributors/bad.webp"]:
            check(path,404)
        check("/api/v1/appreciation-items",404,Host="other.example")
        check("/api/v1/orders",403,"POST",Origin="https://other.example")
        check("/images/contributors/00000000-0000-4000-8000-000000000001.webp",200)
        assert backend.headers["X-Forwarded-For"] == "192.0.2.1"
        assert backend.headers["X-Request-ID"] and backend.headers["X-Request-ID"] != "untrusted"
        assert "Cookie" not in backend.headers and "X-Internal-API-Key" not in backend.headers
        check("/api/v1/contributors/me",200,Cookie="SESSION=fixture")
        assert backend.headers["Cookie"] == "SESSION=fixture"
        assert "X-Internal-API-Key" not in backend.headers
        check("/api/v1/contributors/login",403,"POST")
        check("/api/v1/contributors/login",405)
        check("/api/v1/contributors/me/payment-accounts",200,"POST",Origin="https://contributor.arsr.shop", **{"X-CSRF-TOKEN":"fixture"})
        assert backend.headers["X-CSRF-TOKEN"] == "fixture"
        check("/api/v1/contributors/me/profile",200,"PATCH","x"*5000, Origin="https://contributor.arsr.shop")
        check("/api/v1/contributors/me/transactions?limit=20",200)
        check("/api/v1/webhooks/razorpay",200,"POST",**{"X-Razorpay-Signature":"fixture"})
        assert backend.headers["X-Razorpay-Signature"] == "fixture"
        check("/api/v1/orders",405)
        check("/api/v1/orders/00000000-0000-4000-8000-000000000001/retry",413,"POST","x"*1025)
        for code in [200,200,200,200,429]:
            check("/api/v1/orders",code,"POST",**{"Idempotency-Key":"test"})
        assert backend.headers["Idempotency-Key"] == "test"
        check("/api/v1/orders",200,"POST",ip="192.0.2.2")
        check("/api/v1/operator/categories",404)
        check("/internal/v1/operator/categories",404)
        check("/api/v1/operator/contributors?page=1",200,ip="192.0.2.15",
              **{"X-Manager-Key":"fixture","X-Request-ID":"correlation"})
        assert backend.route == "/internal/v1/operator/contributors?page=1"
        assert backend.headers["X-Internal-API-Key"] == "fixture"
        assert backend.headers["X-Request-ID"] == "correlation"
        assert "Cookie" not in backend.headers and "X-Manager-Key" not in backend.headers
        check("/api/v1/operator/contributors",200,"POST","x"*5000,ip="192.0.2.15",
              **{"X-Manager-Key":"fixture","Content-Type":"application/json"})
        assert backend.route == "/internal/v1/operator/contributors"
        check("/api/v1/operator/payment-accounts",404)
        check("/api/v1/operator/payment-accounts?filter=PENDING",200,ip="192.0.2.16",
              **{"X-Manager-Key":"review"})
        assert backend.route == "/internal/v1/operator/payment-accounts?filter=PENDING"
        identifier = "12345678-1234-4234-8234-123456789012"
        path = f"/operator/contributors/{identifier}/payment-accounts/{identifier}"
        check("/api/v1"+path,200,"PATCH","{}",ip="192.0.2.16",**{"X-Manager-Key":"review"})
        assert backend.route == "/internal/v1"+path
        assert backend.headers["X-Internal-API-Key"] == "review"
        check("/api/v1/operator/pricing",404)
        for suffix,method in [("pricing","GET"),("items","POST"),("items/"+identifier,"PATCH"),("commissions","POST")]:
            check("/api/v1/operator/"+suffix,200,method,ip="192.0.2.17",**{"X-Manager-Key":"pricing"})
            assert backend.route == "/internal/v1/operator/"+suffix
            assert backend.headers["Host"] == "orders"
            assert backend.headers["X-Internal-API-Key"] == "pricing"
        for suffix,target in [("transactions","orders"),("payment-investigations/"+identifier,"payment")]:
            path="/api/v1/operator/"+suffix
            check(path,404)
            check(path,405,"POST",ip="192.0.2.18",**{"X-Manager-Key":"read"})
            check(path,200,ip="192.0.2.18",**{"X-Manager-Key":"read"})
            assert backend.route == "/internal/v1/operator/"+suffix
            assert backend.headers["Host"] == target
        webhook = "/api/v1/webhooks/whatsapp"
        check(webhook,200,"POST","{}",**{"X-Hub-Signature-256":"fixture"})
        assert backend.headers["X-Hub-Signature-256"] == "fixture"
        check(webhook,200,**{"X-WhatsApp-Verify":"fixture","X-WhatsApp-Challenge":"123"})
        assert backend.headers["X-WhatsApp-Verify"] == "fixture"
        check(webhook,405,"PUT")
        check("/api/v1/appreciation-items",200,**{"X-WhatsApp-Verify":"fixture"})
        assert "X-WhatsApp-Verify" not in backend.headers
        print("PASS: operator routes and private headers")
        print("PASS: NGINX public routes, header isolation, webhook, payload limit and independent client budgets")
    finally:
        process.terminate()
        process.wait(timeout=5)
        backend.shutdown()
